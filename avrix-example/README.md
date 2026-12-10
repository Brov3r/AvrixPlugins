<div align="center">
    <h1>Avrix Example</h1>
</div>

<p align="center">
    <img alt="PZ Version" src="https://img.shields.io/badge/Project_Zomboid-42.22+-blue">
    <img alt="Java Version" src="https://img.shields.io/badge/Java-25-orange">
    <img alt="Environment" src="https://img.shields.io/badge/Environment-both-green">
    <img alt="Avrix Loader" src="https://img.shields.io/badge/Avrix_Loader-2.6+-red">
</p>

**Avrix Example** is a standalone schema-2 reference plugin for the Avrix loader. It shows the smallest complete
project: a plugin entrypoint, lifecycle callbacks, metadata, one mixin, tests, a Gradle wrapper and a build that
produces a single distributable JAR.

Use it as a starting point for new plugins, not as production code. The example is never published as a plugin.

## ✨ What It Demonstrates

- A plugin entrypoint that implements `com.avrix.plugins.Plugin`.
- `onInitialize` and `onShutdown` callbacks with SLF4J logging.
- Schema-2 `metadata.yml` with a main entrypoint, a common mixin and declared dependencies.
- A string-targeted mixin for `zombie.Lua.LuaEventManager`.
- Shadow JAR packaging with version substitution in metadata.
- Tests for the packaged metadata and version substitution.

## 📋 Requirements

- JDK 25.
- `libs/projectzomboid.jar` with the Project Zomboid game classes.
- `libs/Avrix-Loader-<version>.jar` from the [Avrix releases](https://github.com/Brov3r/Avrix/releases).

Mixin and MixinExtras are bundled with Avrix Loader. They need no separate dependency and must not be shaded into the
plugin.

## 📁 Project Layout

```text
avrix-example/
├── .gitignore
├── build.gradle
├── settings.gradle
├── gradlew
├── gradlew.bat
├── gradle/wrapper/
│   ├── gradle-wrapper.jar
│   └── gradle-wrapper.properties
├── libs/
│   ├── README.md
│   ├── projectzomboid.jar
│   └── Avrix-Loader-<version>.jar
└── src/
    ├── main/
    │   ├── java/io/github/brov3r/avrixexample/
    │   │   ├── AvrixExamplePlugin.java
    │   │   └── mixin/LuaEventManagerMixin.java
    │   └── resources/metadata.yml
    └── test/java/io/github/brov3r/avrixexample/
        └── AvrixExamplePluginTest.java
```

`libs/*.jar` is ignored by git. Keep the game and loader JARs local.

## 🚀 Build

Run from the project root:

```powershell
.\gradlew.bat build
```

The shaded plugin is written to `build/libs/avrix-example-<version>.jar`, and the sources archive to
`build/libs/avrix-example-<version>-sources.jar`. To run only the packaging step:

```powershell
.\gradlew.bat shadowJar
```

The project includes its own Gradle wrapper, `settings.gradle` and a standalone `build.gradle`. Compile-only
dependencies from `libs/` are used for compilation and are not shaded into the JAR.

## 🧪 Tests

```powershell
.\gradlew.bat check
```

The tests verify that `metadata.yml` is packaged with a resolved version and that it declares the example entrypoint
and mixin class names.

## ⚙️ Metadata Reference

`src/main/resources/metadata.yml` uses schema 2, supported by Avrix 2.6+:

- `environment` filters the whole plugin: `both` (alias `*`), `client` or `server`.
- `entrypoints.main` runs on both sides; `client` and `server` run only in the matching runtime.
- `mixins.common` applies on both sides; `client` and `server` only in the matching runtime. Entries are fully
  qualified class names, not resource paths.
- `dependencies` maps plugin IDs to version constraints; `avrix-loader` and `project-zomboid` are reserved for the
  loader and the game.
- `loadBefore` / `loadAfter` order initialization relative to other plugin IDs, and `conflicts` lists incompatible IDs.

Quote versions and constraints (`">=2.6.0"`, `"*"`) so YAML does not coerce them into numbers.

## 📦 Using It as a Template

1. Copy the whole directory and rename it to your plugin. Keep `.gitignore`, `settings.gradle`, the Gradle wrapper
   and the `src` layout.
2. Put `projectzomboid.jar` and `Avrix-Loader-<version>.jar` into `libs/`.
3. Rename the Java package `io.github.brov3r.avrixexample` and the classes to match the new plugin.
4. Change the plugin `id`, `name`, `description`, `environment`, `contacts`, `dependencies`, `authors` and `license`
   in `metadata.yml`. Keep `schema: 2` and update `entrypoints` and `mixins`; remove side lists the plugin does not use.
5. Set the new version, `archiveBaseName` and manifest attributes in `build.gradle`, and set `rootProject.name` in
   `settings.gradle`.
6. Remove the example mixin and its metadata entry if the plugin does not transform game classes.
7. Add a README and `categories.txt` for the catalog, then build with `.\gradlew.bat build`.

See the official [Avrix documentation](https://github.com/Brov3r/Avrix/blob/main/wiki/wiki-language.md) for the full
metadata, mixin and workshop reference.

## ⚖️ License

This project is licensed under the [MIT License](../LICENSE).
