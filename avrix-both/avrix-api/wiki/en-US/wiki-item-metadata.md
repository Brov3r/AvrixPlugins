[Home](../wiki-language.md) > [Documentation](wiki-main.md) > Item metadata

# 🏷️ Item metadata

`ItemMetadata` stores typed plugin values on a single game item. It is a view over the item's ModData:
keys are flat and namespaced by plugin id, values use the seven `DataValues` types, and nothing is written
to SQLite. Get a view with `ItemMetadata.of(plugin, item)` and use it from the
[item helpers](wiki-utils.md).

---

### 🚀 Quick start: tag a new item

Set metadata inside the `configure` callback of `ItemUtils.addItem`. The callback runs after the item is
created and before insertion and the inventory packet, so the new item arrives with its values.

```java
package com.example.notebooks;

import com.avrix.api.data.DataKey;
import com.avrix.api.data.ItemMetadata;
import com.avrix.api.utils.ItemUtils;
import com.avrix.plugins.PluginData;
import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;

public final class NotebookIssuer {
    private static final DataKey<Long> ISSUED_AT = DataKey.of("issuedAt", Long.class);

    private final PluginData plugin;

    public NotebookIssuer(PluginData plugin) {
        this.plugin = plugin;
    }

    public InventoryItem issue(IsoPlayer player) {
        var added = ItemUtils.addItem(player, "Base.Notebook", 1,
                item -> ItemMetadata.of(plugin, item).set(ISSUED_AT, System.currentTimeMillis()));
        return added.isEmpty() ? null : added.getFirst();
    }

    public long issuedAt(InventoryItem item) {
        return ItemMetadata.of(plugin, item).get(ISSUED_AT, 0L);
    }
}
```

### 🔑 API

| Call | Behavior |
|:-----|:---------|
| `ItemMetadata.of(owner, item)` | View bound to the plugin and the live item. |
| `set(key, value)` | Encodes and stores the value for this plugin. |
| `get(key, fallback)` | Returns the value, or `fallback` when it is missing or incompatible. |
| `has(key)` | `true` only when the value exists and its type matches the key. |
| `remove(key)` | Removes the entry by key name; returns whether something was removed. |
| `clear()` | Removes only this plugin's entries, leaving other plugins' values on the item. |

`owner` is the plugin's `PluginData`. Keys are identified by name and declared type, so a different `DataKey`
instance with the same name and type reads the same value. Names are unique within one plugin, not across the
whole item: two plugins can use the same key name without collision. Use wrapper classes such as `Integer`
and `Long`, not primitives.

`get` never converts types. `set` accepts only a value that matches the key's declared type, so an `Integer`
cannot be written through a `DataKey<Long>`. If an `Integer` was written under a name with a
`DataKey<Integer>`, reading that name with a `DataKey<Long>` is incompatible: `get` returns the fallback and
`has` is `false`. `remove` ignores the type and deletes by name.

### 🧠 Values and limits

Supported values are `String`, `Boolean`, `Integer`, `Long`, `Float`, `Double` and `UUID`. Floating-point
values must be finite, values cannot be `null`, and unpaired surrogates are rejected because they cannot be
encoded as UTF-8. Encoding is the same type-tag format used by `DataValues` (`s:`, `b:`, `i:`, `l:`, `f:`,
`d:`, `u:`), not Java serialization.

Each part has its own **32767 UTF-8 byte** limit: the full key, including its plugin-id prefix, and the
encoded value are limited separately and are not added together. For a `String` the encoded value includes the
two marker bytes (`s:`), so the text itself can be at most **32765 UTF-8 bytes, independent of key length**.
Oversized or invalid keys and values throw `IllegalArgumentException`.

### 🧵 Threading, clients and sync

Read and write metadata on the game thread. ModData belongs to a live item and shares state with the game,
saving and network synchronization; off-thread access can race with them.

Metadata is part of the item's ModData, so the game can send it to clients that see the item. A modified
client can change its local copy: treat metadata as a hint, not as authority, and re-check it on the server
before trusting it for permissions, currency or rewards. Do not store secrets.

Mutating metadata alone sends no packet. The values reach other players only when the game synchronizes the
item through its normal path. Setting values in the `configure` callback places them on the item before
insertion and the inventory packet; for an item that is already in a container, sync it with the game path
that carries item data instead of expecting a bare metadata write to propagate. Values are saved only with
the item through the game's normal save path; `ItemMetadata` is not a durable plugin store.

### 🔄 Transfer and persistence

- **Direct transfer keeps values.** Moving the same item instance between containers or inventories does not
  recreate it, so its ModData and metadata travel with it.
- **Loading and networking create new instances.** After a save/load or network reconstruction, the item is a
  new object: obtain `ItemMetadata.of(plugin, item)` again for that instance. This applies to an ordinary
  world item and to an item inside a nested bag, whose contents are reconstructed too.
- **Native compression keeps different tags; replacement is not a copy.** `CompressIdenticalItems` merges only
  identical items, so items with different metadata stay separate. Replacing, crafting or creating a new
  object, even with the same item ID, does not necessarily copy metadata.
- **Full-table sync and first send.** `SyncItemModDataPacket` replaces the item's whole ModData table, and
  `SyncItemFields` does the same when its incoming moddata is present, so a stale snapshot that omits a key
  removes it on the receiver. For a new item, write metadata in `configure` before the item is sent. Lua or
  modded actions that bypass these paths may not preserve metadata.
- **Multiplayer transfer is server-side.** `ItemTransactionPacket` sends item and container IDs; the server
  finds and moves its own item. Set metadata on the server, where the authoritative item lives.
- **Cooking replacements do not inherit tags.** With `ReplaceOnCooked`, the game copies only `condition:*`
  entries from the old food (`copyConditionStatesFrom`), so Avrix metadata does not follow automatically;
  copy the values to the new item yourself.
