package io.github.brov3r.citizens.dialogue;

import io.github.brov3r.citizens.api.DialogueProvider;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Signs, verifies and decodes opaque dialogue option and input keys.
 * <p>
 * Every key is authenticated with a per-instance HMAC secret so arbitrary or tampered keys are
 * rejected. External provider keys also carry a weak identity binding of the provider instance,
 * which prevents routing old answers to a replacement provider while keeping no player state.
 */
final class DialogueKeyTokens {

    private static final String VERSION_PREFIX = "v1.";
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final int SECRET_BYTES = 32;
    private static final int MAX_TOKEN_LENGTH = 65_536;
    private static final byte KIND_OPTION = 1;
    private static final byte KIND_INPUT = 2;
    private static final byte KIND_EXTERNAL = 3;

    private final SecretKeySpec secret;
    private final Object identityLock = new Object();
    private final ReferenceQueue<DialogueProvider> identityQueue = new ReferenceQueue<>();
    private final Map<IdentityKey, Long> providerIdentities = new HashMap<>();
    private long nextProviderIdentity = 1L;

    /**
     * Creates a token helper with a fresh random signing secret.
     */
    DialogueKeyTokens() {
        byte[] key = new byte[SECRET_BYTES];
        new SecureRandom().nextBytes(key);
        this.secret = new SecretKeySpec(key, HMAC_ALGORITHM);
    }

    /**
     * Creates an opaque key for a selectable option of an internal configured node.
     *
     * @param treeId identifier of the configured dialogue tree
     * @param nodeId identifier of the node that displayed the option
     * @param optionIndex zero-based index of the option in the node definition
     * @return signed opaque option key
     */
    String optionKey(String treeId, String nodeId, int optionIndex) {
        Objects.requireNonNull(treeId, "treeId");
        Objects.requireNonNull(nodeId, "nodeId");
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeByte(KIND_OPTION);
            writeString(output, treeId);
            writeString(output, nodeId);
            output.writeInt(optionIndex);
            output.flush();
            return encode(bytes.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException("Failed to encode dialogue option key", e);
        }
    }

    /**
     * Creates an opaque key for a free-form input action of an internal configured node.
     *
     * @param treeId identifier of the configured dialogue tree
     * @param nodeId identifier of the input node
     * @return signed opaque input action key
     */
    String inputKey(String treeId, String nodeId) {
        Objects.requireNonNull(treeId, "treeId");
        Objects.requireNonNull(nodeId, "nodeId");
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeByte(KIND_INPUT);
            writeString(output, treeId);
            writeString(output, nodeId);
            output.flush();
            return encode(bytes.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException("Failed to encode dialogue input key", e);
        }
    }

    /**
     * Creates an opaque key that routes an answer to an external Java dialogue provider.
     *
     * @param providerId registered identifier of the external dialogue provider
     * @param providerIdentity weak identity binding of the provider instance
     * @param originalKey original option key or input action identifier of the provider
     * @return signed opaque external key
     */
    String externalKey(String providerId, long providerIdentity, String originalKey) {
        Objects.requireNonNull(providerId, "providerId");
        Objects.requireNonNull(originalKey, "originalKey");
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeByte(KIND_EXTERNAL);
            writeString(output, providerId);
            output.writeLong(providerIdentity);
            writeString(output, originalKey);
            output.flush();
            return encode(bytes.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException("Failed to encode external dialogue key", e);
        }
    }

    /**
     * Verifies the signature of an opaque key and decodes its route.
     *
     * @param token opaque key supplied by a dialogue answer, may be null
     * @return decoded key route, or null when the token is missing, forged or malformed
     */
    Key decode(String token) {
        if (token == null || token.length() > MAX_TOKEN_LENGTH
                || !token.startsWith(VERSION_PREFIX)) {
            return null;
        }
        int separator = token.indexOf('.', VERSION_PREFIX.length());
        if (separator < 0 || separator == VERSION_PREFIX.length()
                || separator == token.length() - 1
                || token.indexOf('.', separator + 1) >= 0) {
            return null;
        }
        String payloadPart = token.substring(VERSION_PREFIX.length(), separator);
        String signaturePart = token.substring(separator + 1);
        byte[] suppliedSignature;
        byte[] payload;
        try {
            Base64.Decoder decoder = Base64.getUrlDecoder();
            suppliedSignature = decoder.decode(signaturePart);
            payload = decoder.decode(payloadPart);
        } catch (IllegalArgumentException e) {
            return null;
        }
        byte[] expectedSignature = sign(VERSION_PREFIX + payloadPart);
        // Only accept the exact unpadded representation issued with the dialogue option.
        if (!MessageDigest.isEqual(suppliedSignature, expectedSignature)
                || !Base64.getUrlEncoder().withoutPadding().encodeToString(suppliedSignature).equals(signaturePart)) {
            return null;
        }
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(payload))) {
            byte kind = input.readByte();
            Key decoded;
            switch (kind) {
                case KIND_OPTION -> decoded = new OptionKey(
                        readString(input), readString(input), input.readInt());
                case KIND_INPUT -> decoded = new InputKey(readString(input), readString(input));
                case KIND_EXTERNAL -> decoded = new ExternalKey(
                        readString(input), input.readLong(), readString(input));
                default -> {
                    return null;
                }
            }
            if (input.available() != 0) {
                return null;
            }
            return decoded;
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Returns a stable weak identity binding for a live provider instance.
     * <p>
     * A later provider instance registered under the same dialogue identifier receives a
     * different binding, and garbage-collected providers do not remain strongly referenced.
     *
     * @param provider provider instance to identify
     * @return identity binding unique for the lifetime of the provider instance
     */
    long providerIdentity(DialogueProvider provider) {
        Objects.requireNonNull(provider, "provider");
        synchronized (identityLock) {
            purgeCollectedProviders();
            IdentityKey probe = new IdentityKey(provider, null);
            Long existing = providerIdentities.get(probe);
            if (existing != null) {
                return existing;
            }
            long identity = nextProviderIdentity++;
            providerIdentities.put(new IdentityKey(provider, identityQueue), identity);
            return identity;
        }
    }

    private void purgeCollectedProviders() {
        IdentityKey collected;
        while ((collected = (IdentityKey) identityQueue.poll()) != null) {
            providerIdentities.remove(collected);
        }
    }

    private String encode(byte[] payload) {
        String payloadPart = Base64.getUrlEncoder().withoutPadding().encodeToString(payload);
        String signedPart = VERSION_PREFIX + payloadPart;
        String signaturePart = Base64.getUrlEncoder().withoutPadding().encodeToString(sign(signedPart));
        return signedPart + "." + signaturePart;
    }

    private byte[] sign(String value) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(secret);
            return mac.doFinal(value.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", e);
        }
    }

    private static void writeString(DataOutputStream output, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        output.writeInt(bytes.length);
        output.write(bytes);
    }

    private static String readString(DataInputStream input) throws IOException {
        int length = input.readInt();
        if (length < 0 || length > input.available()) {
            throw new IOException("Invalid dialogue key string length: " + length);
        }
        byte[] bytes = new byte[length];
        input.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    /**
     * Decoded opaque dialogue key route.
     */
    sealed interface Key permits OptionKey, InputKey, ExternalKey {
    }

    /**
     * Route to one option of an internal configured node.
     *
     * @param treeId identifier of the configured dialogue tree
     * @param nodeId identifier of the node that displayed the option
     * @param optionIndex zero-based index of the option in the node definition
     */
    record OptionKey(String treeId, String nodeId, int optionIndex) implements Key {
    }

    /**
     * Route to the free-form input continuation of an internal configured node.
     *
     * @param treeId identifier of the configured dialogue tree
     * @param nodeId identifier of the input node
     */
    record InputKey(String treeId, String nodeId) implements Key {
    }

    /**
     * Route to an external Java dialogue provider bound to one provider instance.
     *
     * @param providerId registered identifier of the external dialogue provider
     * @param providerIdentity weak identity binding of the provider instance
     * @param originalKey original option key or input action identifier of the provider
     */
    record ExternalKey(String providerId, long providerIdentity, String originalKey)
            implements Key {
    }

    private static final class IdentityKey extends WeakReference<DialogueProvider> {
        private final int hash;

        private IdentityKey(DialogueProvider referent,
                            ReferenceQueue<DialogueProvider> queue) {
            super(referent, queue);
            this.hash = System.identityHashCode(referent);
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof IdentityKey key)) {
                return false;
            }
            DialogueProvider mine = get();
            return mine != null && mine == key.get();
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }
}
