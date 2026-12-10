<div align="center">
    <h1>AvrixPlugins</h1>
</div>

<p align="center">
    <img alt="Avrix Loader" src="https://img.shields.io/badge/Avrix_Loader-2.6.2-red">
    <img alt="Avrix API" src="https://img.shields.io/badge/Avrix_API-1.5.0-purple">
    <img alt="Project Zomboid" src="https://img.shields.io/badge/Project_Zomboid-42.22.2-blue">
    <img alt="Java Version" src="https://img.shields.io/badge/Java-25-orange">
    <img alt="Gradle" src="https://img.shields.io/badge/Gradle-9.9.3-02303A">
    <img alt="License" src="https://img.shields.io/github/license/Brov3r/AvrixPlugins">
</p>

Monorepo for [Avrix](https://github.com/Brov3r/Avrix) plugins for Project Zomboid. Every plugin is a separate Gradle
module with its own name, version, metadata and artifact, while build conventions, dependencies and code-quality checks
are shared.

## 📦 Plugins

| Module | Side | Description |
|:---|:---|:---|
| `avrix-both/avrix-api` | Both | Public API plugin with shared contracts and services for Avrix plugins. |
| `avrix-client/chatx` | Client | Custom chat window with tabs, message history, rich rendering, localization and a settings panel. |
| `avrix-server/protegon` | Server | Anti-cheat plugin with packet, inventory, combat, privacy and moderation guards. |
| `avrix-server/richmessages` | Server | Configurable join, leave, death, kill, MOTD and advertisement messages with role/player overrides. |
| `avrix-example` | Both | Minimal schema-2 reference plugin with an entrypoint, metadata and a simple mixin. |

## ✅ Requirements

| Requirement | Details |
|:---|:---|
| **Java** | 25 |
| **Gradle** | Bundled wrapper — `./gradlew` or `.\gradlew.bat` |
| **Runtime JARs** | Placed in the root `libs/` directory |

```text
libs/
├── Avrix-Loader-X.X.X.jar
├── Avrix-API-X.X.X.jar
└── projectzomboid-X.X.X.jar
```

> [!IMPORTANT]
> These JARs are runtime-provided and ignored by Git. Download Avrix Loader and Avrix API from their GitHub Releases,
> and copy `projectzomboid-X.X.X.jar` from a local Project Zomboid installation. A clean clone will not compile until
> all three files are present.

## ⚖️ License

This repository itself and the official website are licensed under the [MIT License](./LICENSE).

Each plugin (module) is licensed separately: a module may also use the MIT License or have its own license. Refer to the
module's `LICENSE` file and README for the exact terms. When a module ships its own license, that license takes
precedence over this repository-wide notice for that module.
