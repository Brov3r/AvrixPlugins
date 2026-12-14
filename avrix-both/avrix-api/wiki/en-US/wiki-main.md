[Home](../wiki-language.md) > Documentation

# 📄 Documentation

Avrix API `1.7.1+` runs on 🧟 Project Zomboid `42.23+` with ⚡ Avrix Loader `2.7.1+` and ☕ JDK `25`.
Features that use the plugin data directory need Avrix Loader `2.7.0+`: `Databases.open(...)`, the
[Data API](wiki-data.md), durable [scheduler](wiki-scheduler.md) tasks and saved [regions](wiki-regions.md).

### 🚀 Connect Avrix API to your plugin

1. If you're starting from scratch, follow the [Avrix Loader documentation](https://github.com/Brov3r/Avrix/blob/main/wiki/wiki-language.md)
   to create a `Plugin` entrypoint and register it in `src/main/resources/metadata.yml` (`schema: 2`).
   Add `avrix-api` to the existing `dependencies` block:

   ```yaml
   dependencies:
     avrix-api: ">=1.7.1"
   ```

2. Get the JAR from [AvrixPlugins releases](https://github.com/Brov3r/AvrixPlugins/releases) or build it from the
   repository root with `.\gradlew.bat :avrix-both:avrix-api:shadowJar` (output: `avrix-both/avrix-api/build/libs/`).
   To import API classes in a standalone Gradle project, put that JAR in `libs/` and add it to `build.gradle`:

   ```groovy
   dependencies {
       compileOnly files('libs/Avrix-API-1.7.1.jar')
   }
   ```

   Match the filename to your JAR. In the AvrixPlugins multi-project build, use
   `compileOnly project(':avrix-both:avrix-api')` instead.
3. Keep Avrix API as a separate plugin: put its JAR and your built plugin JAR in the `plugins/` directory
   of the client or dedicated server and start it through Avrix Loader.

---

### 📁 Find a recipe by task

| I want to… | Read |
|:-----------|:-----|
| React to a player joining or another game event | [🏃 Game events](wiki-events.md) |
| Delay or repeat work, hand a result back to the game thread, or keep tasks across restarts | [⏱️ Scheduler](wiki-scheduler.md) |
| Exchange plugin messages between client and server | [🌐 Network API](wiki-network.md) |
| Find a player, send a server message, or work with items and the world | [🧰 Utility API](wiki-utils.md) |
| Add a widget to the client overlay | [🖥️ UI API](wiki-ui.md) |
| Ship Lua scripts with a plugin | [📜 Lua scripts](wiki-lua.md) |
| Translate plugin messages | [🌍 Localization](wiki-localization.md) |
| Put named values like `%player_name%` into text | [🔤 Placeholders](wiki-placeholders.md) |
| Register a command for chat or the server console | [💬 Commands](wiki-commands.md) |
| Restrict an action by role or permission | [🛡️ Roles and permissions](wiki-permissions.md) |
| Load and save plugin settings | [⚙️ Configuration files](wiki-config.md) |
| Store plugin data in a local SQLite database | [🗄️ Database API](wiki-database.md) |
| Keep typed plugin records without writing SQL | [🧩 Data API](wiki-data.md) |
| Store named world areas with typed data | [🗺️ Regions](wiki-regions.md) |
| Keep typed values on a single game item | [🏷️ Item metadata](wiki-item-metadata.md) |
