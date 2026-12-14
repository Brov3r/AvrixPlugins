<div align="center">
    <h1>AvrixPlugins</h1>
</div>

<p align="center">
    <img alt="Avrix Loader" src="https://img.shields.io/badge/Avrix_Loader-2.7.1+-red">
    <img alt="Project Zomboid" src="https://img.shields.io/badge/Project_Zomboid-42.23.0-blue">
    <img alt="Java Version" src="https://img.shields.io/badge/Java-25-orange">
    <img alt="Gradle" src="https://img.shields.io/badge/Gradle-9.9.3-02303A">
    <img alt="CodeQL" src="https://img.shields.io/github/actions/workflow/status/Brov3r/AvrixPlugins/codeql.yml?label=CodeQL">
    <a href="https://github.com/Brov3r/AvrixPlugins/actions/workflows/gradle.yml"><img alt="Gradle CI" src="https://img.shields.io/github/actions/workflow/status/Brov3r/AvrixPlugins/gradle.yml?branch=main&amp;label=Gradle%20CI"></a>
    <img alt="License" src="https://img.shields.io/github/license/Brov3r/AvrixPlugins">
</p>

Monorepo for [Avrix](https://github.com/Brov3r/Avrix) plugins for Project Zomboid. Every plugin is a separate Gradle
module with its own name, version, metadata and artifact, while build conventions, dependencies and code-quality checks
are shared.

<sub>Note: AI tools tools were used in the development of some plugins..</sub>

## 📦 Plugins

See the full plugin catalog at [brov3r.github.io/AvrixPlugins](https://brov3r.github.io/AvrixPlugins/).

## ✅ Requirements

| Requirement | Details |
|:---|:---|
| **[Java](https://adoptium.net/temurin/releases/?version=25)** | 25 |
| **[Gradle](https://gradle.org/)** | Bundled wrapper — `./gradlew` or `.\gradlew.bat` |
| **Avrix Loader (runtime)** | `2.7.1+` — required to run plugins on Project Zomboid `42.23` |
| **Avrix Loader (build)** | Gradle downloads `com.github.Brov3r:Avrix:v2.7.0` from [JitPack](https://jitpack.io/#Brov3r/Avrix/v2.7.0) |
| **Project Zomboid JAR** | Copy the JAR from a local [Project Zomboid](https://store.steampowered.com/app/108600/Project_Zomboid/) installation into the root `libs/` directory as `projectzomboid.jar` or `projectzomboid-X.X.X.jar` |

> [!IMPORTANT]
> A clean clone needs the local game JAR, which is ignored by Git. The root build uses Avrix and the game JAR
> to compile plugins and run tests. Both are provided at runtime and neither is bundled into plugin JARs.

The JitPack artifact already includes Mixin, MixinExtras, ASM and SLF4J. Plugins that use these libraries do not need
separate dependencies for them.

## ⚖️ License

This repository itself and the official website are licensed under the [MIT License](./LICENSE).

Each plugin (module) is licensed separately: a module may also use the MIT License or have its own license. Refer to the
module's `LICENSE` file and README for the exact terms. When a module ships its own license, that license takes
precedence over this repository-wide notice for that module.
