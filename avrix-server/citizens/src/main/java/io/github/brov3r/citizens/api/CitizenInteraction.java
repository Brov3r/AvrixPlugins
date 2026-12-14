package io.github.brov3r.citizens.api;

import io.github.brov3r.citizens.npc.Citizen;
import zombie.characters.IsoPlayer;
import zombie.network.PacketTypes;

import java.nio.ByteBuffer;
import java.util.Objects;

/**
 * Immutable incoming interaction between a real player and a citizen NPC.
 * <p>
 * The payload contains only the bytes that remain after the two-short packet header and is
 * limited to {@link #MAX_PAYLOAD_BYTES} bytes. The payload is copied defensively and can only be
 * read through fresh read-only buffers that preserve the byte order of the source buffer.
 *
 * @param player real game player that sent the interaction, never null
 * @param npc citizen NPC targeted by the interaction, never null
 * @param onlineId temporary online identifier of the targeted citizen
 * @param type incoming packet type, never null
 * @param payload raw packet buffer whose bytes after the two-short header become the immutable
 *                payload
 */
public record CitizenInteraction(IsoPlayer player, Citizen npc, short onlineId,
                                 PacketTypes.PacketType type, ByteBuffer payload) {

    /**
     * Number of header bytes skipped before copying the payload.
     */
    public static final int HEADER_BYTES = 2 * Short.BYTES;

    /**
     * Maximum number of payload bytes copied after the header.
     */
    public static final int MAX_PAYLOAD_BYTES = 64;

    /**
     * Creates a validated immutable interaction and defensively copies the payload bytes that
     * follow the two-short header.
     *
     * @param player real game player that sent the interaction
     * @param npc citizen NPC targeted by the interaction
     * @param onlineId temporary online identifier of the targeted citizen
     * @param type incoming packet type
     * @param payload raw packet buffer whose bytes after the two-short header become the payload
     * @throws NullPointerException if player, npc, type, or payload is null
     * @throws IllegalArgumentException if payload has fewer than {@link #HEADER_BYTES} remaining
     *                                  bytes or more than {@link #MAX_PAYLOAD_BYTES} bytes after
     *                                  the header
     */
    public CitizenInteraction {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(npc, "npc");
        Objects.requireNonNull(type, "type");
        payload = copyPayload(payload);
    }

    /**
     * Returns a fresh read-only view of the immutable payload.
     * <p>
     * Every call returns an independent buffer positioned at the first payload byte with the byte
     * order of the source buffer, so changing the returned buffer cannot affect the interaction or
     * another view.
     *
     * @return fresh read-only buffer containing the payload bytes
     */
    @Override
    public ByteBuffer payload() {
        return freshReadOnly(payload);
    }

    /**
     * Copies the remaining bytes after the two-short header into an immutable read-only buffer.
     *
     * @param source source buffer positioned at the start of the packet header
     * @return read-only buffer with the copied payload and source byte order
     * @throws NullPointerException if source is null
     * @throws IllegalArgumentException if source is too short or has too many payload bytes
     */
    static ByteBuffer copyPayload(ByteBuffer source) {
        Objects.requireNonNull(source, "payload");
        ByteBuffer view = source.duplicate();
        if (view.remaining() < HEADER_BYTES) {
            throw new IllegalArgumentException(
                    "Packet buffer must contain a two-short header: " + view.remaining());
        }
        view.position(view.position() + HEADER_BYTES);
        int length = view.remaining();
        if (length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException(
                    "Interaction payload must be at most " + MAX_PAYLOAD_BYTES + " bytes: "
                            + length);
        }
        byte[] copy = new byte[length];
        view.get(copy);
        ByteBuffer stored = ByteBuffer.wrap(copy).order(source.order());
        return stored.asReadOnlyBuffer().order(source.order());
    }

    /**
     * Creates a fresh read-only view preserving the byte order of the stored payload.
     *
     * @param source stored payload buffer
     * @return fresh read-only buffer with the same bytes, bounds, and order
     */
    static ByteBuffer freshReadOnly(ByteBuffer source) {
        ByteBuffer view = source.asReadOnlyBuffer();
        return view.order(source.order());
    }
}
