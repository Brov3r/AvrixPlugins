[Home](../wiki-language.md) > [Documentation](wiki-main.md) > Network API

# 🌐 Network API

Avrix API 1.6.0 lets multiplayer plugins send their own named messages over Project Zomboid's command
transport. Install Avrix API and the plugin that handles your messages on both ends. Use a channel for a
plugin-owned message; use [native packets](#-inspect-native-packets) when you need the game's own protocol.

### 💬 Request server status from the client

Use your plugin ID as the channel name. Register `registerServer()` on the dedicated server and
`registerClient(...)` on clients during plugin initialization. Call `requestStatus()` from a client action
once the local character has joined. The reply returns to the connection that made the request.

```java
import com.avrix.api.network.NetworkChannel;
import com.avrix.api.network.NetworkManager;

import java.util.Map;
import java.util.function.Consumer;

public final class BoardStatus {
    private static final String MODULE = "notice-board";
    private static final NetworkChannel CHANNEL = NetworkManager.channel(MODULE);

    public static void registerServer() {
        CHANNEL.on("status-request", (context, payload) -> {
            if (context.isServer() && context.player() != null && context.connection() != null) {
                CHANNEL.sendToClient(context.connection(), "status-reply", Map.of("status", "online"));
            }
        });
    }

    public static void registerClient(Consumer<String> showStatus) {
        CHANNEL.on("status-reply", (context, payload) -> {
            if (context.isClient() && payload.get("status") instanceof String status) {
                showStatus.accept(status);
            }
        });
    }

    public static boolean requestStatus() {
        return CHANNEL.sendToServer("status-request", Map.of());
    }

    public static void unregister() {
        NetworkManager.unregister(MODULE);
    }
}
```

Call `unregister()` on plugin shutdown. Channel and command names are case-sensitive; surrounding
whitespace is stripped, blank names are rejected, and names are limited to 64 and 128 Java string units
respectively. The receiver gets numbers as `Double`. Nested maps, lists, and arrays become tables; null
values are omitted. Use `context.player()` and the server's own state when deciding what a client may do.

### 📣 Select recipients on the server

| Send to | Call on your `NetworkChannel` |
|:--------|:------------------------------|
| An active connection | `sendToClient(connection, command, payload)` |
| A player's connection | `sendToPlayer(player, command, payload)` |
| All fully connected clients | `broadcast(command, payload)` |
| Everyone fully connected except the sender | `broadcast(context.connection(), command, payload)` |
| Fully connected clients relevant to a world position | `broadcastRelative(command, x, y, payload)` |

These calls accept a map or a byte array. Broadcast exclusion applies to the actual connection and any
connection with the same GUID. A `null` exclusion skips nobody. Nearby recipients are selected using
the game's network relevance rules.

### 🔢 Send a binary revision number

Use a distinct command for each layout. Add this to the notice board's server code, and register the
handler on the client. The client checks the length before reading the big-endian `long`.

```java
import com.avrix.api.network.BinaryPacketWriter;
import com.avrix.api.network.NetworkChannel;
import com.avrix.api.network.NetworkManager;
import zombie.characters.IsoPlayer;

import java.util.function.LongConsumer;

public final class BoardRevision {
    private static final NetworkChannel CHANNEL = NetworkManager.channel("notice-board");

    public static boolean send(IsoPlayer player, long revision) {
        byte[] payload = new BinaryPacketWriter().putLong(revision).toByteArray();
        return CHANNEL.sendToPlayer(player, "revision", payload);
    }

    public static void registerClient(LongConsumer showRevision) {
        CHANNEL.onBinary("revision", (context, payload) -> {
            if (context.isClient() && payload.remaining() == Long.BYTES) {
                showRevision.accept(payload.getLong());
            }
        });
    }
}
```

Read fields in the same order and width used to write them. One raw binary payload can contain up to
**24,573 bytes** (`NetworkManager.MAX_BINARY_PAYLOAD_BYTES`), since the transport carries it in a
Base64 string. A command has one handler: registering `on` and then `onBinary` for the same command
replaces the first handler.

### 📡 Inspect native packets

Register a [Java event listener](wiki-events.md) like this one on a client to log the size of kick packets,
including kicks handled during loading.

```java
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.network.NetworkSide;
import com.avrix.api.network.PacketReceivedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.network.PacketTypes;

public final class KickPacketLog {
    private static final Logger LOGGER = LoggerFactory.getLogger(KickPacketLog.class);

    @SubscribeEvent(AvrixEvents.PACKET_RECEIVED)
    private void onPacket(PacketReceivedEvent event) {
        if (event.side() == NetworkSide.CLIENT && event.type() == PacketTypes.PacketType.Kicked) {
            LOGGER.debug("Received Kicked packet ({} payload bytes)", event.payload().remaining());
        }
    }
}
```

`Avrix_PacketReceived` observes normal client and server handler entry, before the game's checks. During
client loading it fires only when the loading handler reports success. A record passed to the normal
handler instead is observed there. This event observes these game handlers; it does not report every
datagram or a separate packet path that bypasses them.

Each subscription reads a read-only snapshot at the game's original cursor. Repeated `event.payload()`
calls within that subscription continue at its current cursor. Reading does not move the game's cursor
or another subscriber's cursor. `event.connection()` is available on the server and is `null` on the client.

To send an existing game packet, match its side and `setData` contract. For example, on an active server
`NetworkPackets.sendToConnection(connection, PacketTypes.PacketType.SyncClock)` sends the current server
clock; the packet reads game state itself and takes no values.

### 🩺 Diagnose a failed send

- **A send returns `false`:** Check the sending side, local player or destination, and the log entry for
  the module and command. A broadcast with no eligible recipients also returns `false`.
- **A map is rejected:** Each serialized string key or value, including nested ones, can contain up to
  **32,767 UTF‑8 bytes**. The full command, including both names, table framing, and the client player slot
  when present, must fit in **1,000,000 bytes** in 42.22.2. Keep messages small; the API does not split them.
- **A send returns `true` but nothing runs on the other end:** `true` is a local send result, without an
  acknowledgement from the receiver. Check the exact module and command, the receiver's registered
  format, and whether both plugins are active. The game's own transport limits still apply.
