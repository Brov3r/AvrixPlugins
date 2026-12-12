<div align="center">
    <h1>AvrixPlugins</h1>
</div>

<p align="center">
    <img alt="Avrix Loader" src="https://img.shields.io/badge/Avrix_Loader-2.6.2-red">
    <img alt="Project Zomboid" src="https://img.shields.io/badge/Project_Zomboid-42.22.2-blue">
    <img alt="Java Version" src="https://img.shields.io/badge/Java-25-orange">
    <img alt="Gradle" src="https://img.shields.io/badge/Gradle-9.9.3-02303A">
    <img alt="CodeQL" src="https://img.shields.io/github/actions/workflow/status/Brov3r/AvrixPlugins/codeql.yml?label=CodeQL">
    <img alt="License" src="https://img.shields.io/github/license/Brov3r/AvrixPlugins">
</p>

Monorepo for [Avrix](https://github.com/Brov3r/Avrix) plugins for Project Zomboid. Every plugin is a separate Gradle
module with its own name, version, metadata and artifact, while build conventions, dependencies and code-quality checks
are shared.

## 📦 Plugins

See the full plugin catalog at [brov3r.github.io/AvrixPlugins](https://brov3r.github.io/AvrixPlugins/).

## ✅ Requirements

| Requirement | Details |
|:---|:---|
| **[Java](https://adoptium.net/temurin/releases/?version=25)** | 25 |
| **[Gradle](https://gradle.org/)** | Bundled wrapper — `./gradlew` or `.\gradlew.bat` |
| **Runtime JARs** | [`Avrix-Loader`](https://github.com/Brov3r/Avrix/releases) and [`projectzomboid`](https://store.steampowered.com/app/108600/Project_Zomboid/), placed in the root `libs/` directory |

```text
libs/
├── Avrix-Loader-X.X.X.jar
└── projectzomboid-X.X.X.jar
```

> [!IMPORTANT]
> These JARs are runtime-provided and ignored by Git. Download Avrix Loader from its GitHub Releases, and copy
> `projectzomboid-X.X.X.jar` from a local Project Zomboid installation. A clean clone will not compile until both
> files are present.

## ⚖️ License

This repository itself and the official website are licensed under the [MIT License](./LICENSE).

Each plugin (module) is licensed separately: a module may also use the MIT License or have its own license. Refer to the
module's `LICENSE` file and README for the exact terms. When a module ships its own license, that license takes
precedence over this repository-wide notice for that module.
