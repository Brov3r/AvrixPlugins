<div align="center">
    <h1>ChatX</h1>
</div>

<p align="center">
    <img alt="PZ Version" src="https://img.shields.io/badge/Project_Zomboid-42.22+-blue">
    <img alt="Java Version" src="https://img.shields.io/badge/Java-25-orange">
    <img alt="Environment" src="https://img.shields.io/badge/Environment-client-green">
    <img alt="Avrix Loader" src="https://img.shields.io/badge/Avrix_Loader-2.6+-red">
    <img alt="Avrix API" src="https://img.shields.io/badge/Avrix_API-1.5+-purple">
</p>

**ChatX** is a client-side [Avrix](https://github.com/Brov3r/Avrix) plugin that replaces the default Project Zomboid
chat box with a customizable interface and rich message rendering.

## 🚀 Quick Start

1. Install the [Avrix Loader](https://github.com/Brov3r/Avrix/releases) `2.6+` into the game root.
2. Download [Avrix API](https://github.com/Brov3r/Avrix-API/releases) `1.5+` and
   [ChatX](https://github.com/Brov3r/AvrixPlugins/releases) `1.0.0`, then place both JARs into `plugins/`.
3. Start Project Zomboid through the Avrix Loader.

## ✨ Features

- Custom chat window with room tabs and unread message counters
- Per-channel message history with configurable fade and closed-chat text opacity
- Chat levels, private messages with recipient display, and radio messages
- Rich message markup with role icons, colors, and music note rendering
- Adjustable font size, window opacity, text shadow, and message history limit
- Clear-chat action and reset-to-default controls for every setting
- Localization: English, Russian, German, French, Spanish, Portuguese (PT/BR), Chinese (Simplified), Japanese

## 📸 Demo

<p align="center">
    <img src="./assets/demo-interface.png" alt="ChatX chat window with tabs, settings panel and message composer" width="760">
</p>

<p align="center">
    <img src="./assets/demo-history.png" alt="ChatX message history across different chat channels" width="520">
</p>

## 📦 Dependencies

- [Avrix Loader](https://github.com/Brov3r/Avrix) `2.6+`
- [Avrix API](https://github.com/Brov3r/Avrix-API) `1.5.0+`
- Project Zomboid Build `42.22+`
- Java `25` (provided by the Avrix runtime)

## 🔨 Build

From the monorepo root:

```powershell
.\gradlew.bat :avrix-client:chatx:build
```

The result is `avrix-client/chatx/build/libs/chatx-1.0.0.jar`. Avrix Loader, Avrix API, and Project Zomboid are declared
`compileOnly`; their JARs are provided by the shared monorepo `libs/` directory.

## ⚖️ License

This project is licensed under the [MIT License](./LICENSE).
