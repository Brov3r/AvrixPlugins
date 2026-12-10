[Home](../wiki-language.md) > [Documentation](wiki-main.md) > Plugin localization

## 🌍 Plugin localization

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

Use `%1`–`%9` for arguments and `%%` for a literal percent sign. Missing messages fall back through the game's base languages and then its default language. If no translation exists, `get` returns the full game key (possibly prefixed in debug mode). Native translation reloads do not require another `load` call.

If the JAR is unavailable, no catalogs are found, or a catalog is invalid, `load` throws `UncheckedIOException` without registering a partial set. For a catalog at a custom location, use `PluginTranslations.register(pluginId, language, resourceUrl)`.

To load every language from a directory, use `load(data, directory)`. The directory is not scanned recursively; files must be named `<LANGUAGE>.json`:

```java
Path langDirectory = data.getDataDirectory().orElseThrow().resolve("lang");
messages = PluginTranslations.load(data, langDirectory);
```

`load(data)` and `load(data, directory)` replace previously registered catalogs for the plugin, so removed keys do not survive a reload. To overlay external catalogs on packaged ones, call `PluginTranslations.load(data)` first and then `PluginTranslations.registerDirectory(data.id(), directory)`. To replace a complete language catalog or the whole plugin catalog explicitly, use `replace(pluginId, language, resourceUrl)` or `replaceDirectory(pluginId, directory)`. For a single key, use `replaceKey(pluginId, language, key, value)`. Directory loading validates every file before publishing anything, so an invalid file does not register a partial set.

### Looking up messages in Lua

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
