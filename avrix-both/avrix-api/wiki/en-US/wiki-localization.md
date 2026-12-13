[Home](../wiki-language.md) > [Documentation](wiki-main.md) > Plugin localization

## 🌍 Plugin localization

[Named placeholders](#-named-placeholders) · [Updating catalogs](#-updating-catalogs) ·
[Caching labels](#-caching-labels) · [Lua lookups](#-looking-up-messages-in-lua) · [Events](wiki-events.md)

Place one UTF-8 JSON file per language in `src/main/resources/lang/`. Name each file after its Project Zomboid language code. For example:

| File | Contents |
|---|---|
| `lang/EN.json` | `{"welcome": "Welcome, %1!"}` |
| `lang/RU.json` | `{"welcome": "Добро пожаловать, %1!"}` |

Load the catalogs once on the game thread. `load(data)` takes the ID and JAR from `PluginData` and finds all `lang/*.json` files. To add a language, place another file in the same directory.

```java
import com.avrix.api.localization.PluginTranslations;
import com.avrix.plugins.PluginData;

// Inside the plugin class:
private PluginTranslations messages;

@Override
public void onInitialize(PluginData data) {
    messages = PluginTranslations.load(data);
}

public String welcome(String playerName) {
    return messages.get("welcome", playerName);
}
```

Use `%1`–`%9` for arguments and `%%` for a literal percent sign. Missing messages fall back through the
game's base languages and then its default language. If no translation exists, `get` returns the full game
key (possibly prefixed in debug mode). Use `messages.get(...)` in render code: during a reload it reads the
previous complete snapshot until the new one is ready. You do not need to call `load` again when the game reloads.

### 🧩 Named placeholders

Rendered text may mix named tokens such as `%player_name%` with `%1`–`%9`. Include the player in the context and
call `getResolved`:

```java
String line = messages.getResolved("welcome", PlaceholderContext.of(player), 3);
```

For `{"welcome": "Welcome, %player_name%! You have %1 new reports."}` the result is
`Welcome, Alex! You have 3 new reports.` Named values are read from the context first, then from registered
[placeholders](wiki-placeholders.md); `%1`–`%9`, `%%` and single-pass replacement behave exactly as in `get`.

### 📂 Updating catalogs

If the JAR is unavailable, no catalogs are found, or a catalog is invalid, `load` throws `UncheckedIOException`
and keeps the working set. Save each file as UTF-8 with one JSON object. Use double quotes for keys and values;
duplicate keys, comments and trailing commas are invalid.

To load every language from a directory, use `load(data, directory)`. The directory is not scanned recursively; files must be named `<LANGUAGE>.json`:

```java
Path langDirectory = data.getDataDirectory().orElseThrow().resolve("lang");
messages = PluginTranslations.load(data, langDirectory);
```

`load(data)` and `load(data, directory)` replace previously registered catalogs for the plugin. To overlay
external catalogs on bundled ones, call `PluginTranslations.load(data)` and then
`PluginTranslations.registerDirectory(data.id(), directory)`. Use `replace(pluginId, language, resourceUrl)`
to replace one language or `replaceDirectory(pluginId, directory)` to replace the entire set. Use
`register(pluginId, language, resourceUrl)` to overlay one file, or `replaceKey(pluginId, language, key, value)`
to change one message. Make these updates on the game thread.

### 🔄 Caching labels

If your plugin caches rendered labels, refresh them on `Avrix_TranslationsUpdated`. Import `AvrixEvents`,
`EventManager`, and `SubscribeEvent` from `com.avrix.api.events`. In the plugin class with the `messages`
field from the first example:

```java
private volatile String actionLabel;

@Override
public void onInitialize(PluginData data) {
    messages = PluginTranslations.load(data);
    refreshLabels();
    EventManager.register(this);
}

@SubscribeEvent(AvrixEvents.TRANSLATIONS_UPDATED)
private void onTranslationsUpdated(String languageCode) {
    refreshLabels();
}

private void refreshLabels() {
    actionLabel = messages.get("action.label");
}

@Override
public void onShutdown() {
    EventManager.unregister(this);
}
```

Add `"action.label": "Open storage"` to the English catalog. The event runs after the game reloads translations
and Avrix restores the plugin catalogs, or once after a catalog operation actually changes the messages in use.
A directory update that changes several active catalogs emits one event. An inactive-language edit, an edit with
no visible effect, or a failed read emits none. `languageCode` is the current language of this client or server,
such as `EN`. Read labels in the listener; an update made inside it does not emit a nested notification.

### 🌙 Looking up messages in Lua

After Java registers the catalogs, use the game's global functions. Here `my-plugin` is the ID from `metadata.yml`, and `welcome` is the key from the JSON example above:

```lua
local prefix = "UI_Avrix:my-plugin:"
local function greeting(playerName)
    return getTextOrNull(prefix .. "welcome.vip", playerName)
        or getText(prefix .. "welcome", playerName)
end

local message = greeting("Alex")
-- With the English catalog: "Welcome, Alex!"
```

`getTextOrNull` returns `nil` if the key is missing from every applicable language, so an optional `welcome.vip` message can fall back to `welcome`. A missing key passed to `getText` becomes the returned text and does not trigger Lua's `or`.

To display a message in the player's language, call `greeting` on the client with the plugin catalogs loaded there. A server-side lookup uses the server's language.
