<div align="center">
    <h1>ChatX</h1>
</div>

<p align="center">
    <img alt="PZ Version" src="https://img.shields.io/badge/Project_Zomboid-42.23+-blue">
    <img alt="Java Version" src="https://img.shields.io/badge/Java-25-orange">
    <img alt="Environment" src="https://img.shields.io/badge/Environment-client-green">
    <img alt="Avrix Loader" src="https://img.shields.io/badge/Avrix_Loader-2.7.1+-red">
    <img alt="Avrix API" src="https://img.shields.io/badge/Avrix_API-1.7.1+-purple">
</p>

**ChatX** is a client-side [Avrix](https://github.com/Brov3r/Avrix) plugin that replaces the default Project Zomboid
chat box with a customizable interface and rich message rendering.

## 🚀 Quick Start

1. Install the [Avrix Loader](https://github.com/Brov3r/Avrix/releases) `2.7.1+` into the game root.
2. Download [Avrix API](https://github.com/Brov3r/AvrixPlugins/releases) `1.7.1+` and
   [ChatX](https://github.com/Brov3r/AvrixPlugins/releases) `1.1.1`, then place both JARs into `plugins/`.
3. Start Project Zomboid through the Avrix Loader.

## ✨ Features

- Per-channel message history with configurable fade and closed-chat text opacity
- Chat levels, private messages with recipient display, and radio messages
- Rich message markup with role icons, colors, music note rendering, and highlighted `@mentions` and full
  nicknames of players known to the client, with or without `@` and case-insensitive
- Input history for messages and commands, with draft restoration
- Quick replies and a context menu for copying messages and usernames
- Optional sound when another player mentions your name, with or without `@`
- Slow Mode countdown next to the composer that keeps commands available
- Gear menu for the title bar, grouping of consecutive messages, and message spacing from 0 to 16 px
- Adjustable font size, window opacity, text shadow, and message history limit (confirmed with Enter)
- Clear-chat action and reset-to-default controls for every setting
- Localization: English, Russian, German, French, Spanish, Portuguese (PT/BR), Chinese (Simplified), Japanese

## 🕹️ Usage

- Press `↑`/`↓` in the message field to browse the last 50 messages and commands sent in the current session.
  Going down past the newest entry restores your draft. Press Enter or click Send to send the selected text.
- The message author's name is underlined on hover; left-click it to prepare a Whisper when the channel allows it.
- Left-click an underlined web address in a message to open it in your browser. HTTP and HTTPS links work in
  any domain zone; bare addresses such as `discord.gg`, `t.me` or `example.com` open over HTTPS, while less
  common domain extensions require `http://` or `https://`.
- Right-click a message to copy its plain text, the username, or the full line, or to reply to it.
- The composer shows the Slow Mode countdown in seconds. Commands remain available while it counts down.
- Open the gear menu to show or hide the title bar, group consecutive messages from the same player, channel,
  and recipient within one displayed minute (off by default), and set spacing from 0 to 16 (default 3). Re-enable
  the title bar to drag the window; its position and size are remembered.

## 📸 Demo

<p align="center">
    <img src="./assets/demo-interface.png" alt="ChatX chat window with tabs, settings panel and message composer" width="760">
</p>

<p align="center">
    <img src="./assets/demo-history.png" alt="ChatX message history across different chat channels" width="520">
</p>

## 📦 Dependencies

- [Avrix Loader](https://github.com/Brov3r/Avrix) `2.7.1+`
- [Avrix API](https://github.com/Brov3r/Avrix-API) `1.7.1+`
- Project Zomboid Build `42.23+`
- Java `25` (provided by the Avrix runtime)

## 🔨 Build

From the monorepo root:

```powershell
.\gradlew.bat :avrix-client:chatx:build
```

The result is `avrix-client/chatx/build/libs/chatx-1.1.1.jar`. Avrix Loader, Avrix API, and Project Zomboid are declared
`compileOnly`; their JARs are provided by the shared monorepo `libs/` directory.

## ⚖️ License

This project is licensed under the [MIT License](./LICENSE).
