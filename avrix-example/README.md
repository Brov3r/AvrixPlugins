<div align="center">
    <h1>Avrix Example</h1>
</div>

<p align="center">
    <img alt="PZ Version" src="https://img.shields.io/badge/Project_Zomboid-42.22+-blue">
    <img alt="Java Version" src="https://img.shields.io/badge/Java-25-orange">
    <img alt="Environment" src="https://img.shields.io/badge/Environment-both-green">
    <img alt="Avrix Loader" src="https://img.shields.io/badge/Avrix_Loader-2.6+-red">
    <img alt="Avrix API" src="https://img.shields.io/badge/Avrix_API-1.5+-red">
</p>

**Avrix Example** is a minimal schema-2 reference plugin for the Avrix loader. It demonstrates the plugin lifecycle,
metadata, a simple mixin and a build setup that produces a single distributable JAR.

Use it as a starting point for new plugins, not as production code.

## ✨ What It Demonstrates

- A plugin entrypoint that implements `com.avrix.plugins.Plugin`.
- Initialization and shutdown callbacks with SLF4J logging.
- Schema-2 `metadata.yml` with a main entrypoint and a common mixin.
- A string-targeted mixin for `zombie.Lua.LuaEventManager`.
- Shadow JAR packaging with version substitution in metadata.
- Tests for the packaged metadata and the plugin contract.

## 🚀 Build

From the monorepo root:

```powershell
.\gradlew.bat :avrix-example:build
```

## 🧪 Tests

```powershell
.\gradlew.bat :avrix-example:check
```

The tests verify that `metadata.yml` is packaged with a resolved version, the entrypoint and mixin class names, and
that the entrypoint implements the Avrix `Plugin` contract.

## 📦 Using It as a Template

1. Copy `avrix-example` under `avrix-client/` or `avrix-server/` and rename the directory.
2. Change the Java package, plugin `id`, `name` and version.
3. Update the entrypoint and mixin class names in `metadata.yml`.
4. Remove the example mixin if the plugin does not transform game classes.
5. Build with `.\gradlew.bat :<side>:<module>:build`.

## ⚖️ License

This project is licensed under the [MIT License](../LICENSE).
