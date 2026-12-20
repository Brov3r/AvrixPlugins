<div align="center">
    <h1>BetterMap</h1>
</div>

<p align="center">
    <img alt="PZ Version" src="https://img.shields.io/badge/Project_Zomboid-42.23+-blue">
    <img alt="Java Version" src="https://img.shields.io/badge/Java-25-orange">
    <img alt="Environment" src="https://img.shields.io/badge/Environment-client-green">
    <img alt="Avrix Loader" src="https://img.shields.io/badge/Avrix_Loader-2.7.1+-red">
    <img alt="Avrix API" src="https://img.shields.io/badge/Avrix_API-1.7.1+-purple">
</p>

**BetterMap** is a client-side [Avrix](https://github.com/Brov3r/Avrix) plugin that replaces the Project Zomboid
world map and minimap in single-player and multiplayer. Plan a route, mark a safe house, or find the last place
you saw a vehicle.

## 🚀 Quick Start

1. Install [Avrix Loader](https://github.com/Brov3r/Avrix/releases) `2.7.1+` in the game root.
2. Download [Avrix API](https://github.com/Brov3r/AvrixPlugins/releases) `1.7.1+` and
   [BetterMap](https://github.com/Brov3r/AvrixPlugins/releases/tag/bettermap/v1.0.0) `1.0.0`.
   Place both plugin JARs in `plugins/`. The `-sources.jar` file is for developers.
3. Start Project Zomboid through Avrix Loader and open a save or join a server.

## ✨ Features

- Search for places, saved pins, and coordinates on the full-screen map.
- Plan routes with multiple stops. Routes favor roads and can cross explored open ground or forest
  when the road network is disconnected.
- Save categorized pins, sketch on the map, and measure distances with the ruler.
- Move and resize the minimap, switch between round and square shapes, and enable heading-up rotation
  or speed-based zoom.
- Keep your theme, layers, camera settings, and minimap layout across sessions for each world.
- See nearby vehicles in amber and remembered locations in blue-gray. Returning to a location updates
  the marker or removes it once the empty spot is visible.
- Enable **Trail**, **Zombies**, and **Animals** independently. All three layers start hidden.
  Zombie and animal markers only appear in the character's field of view.

## 🕹️ Usage

- Open the world map with your usual map key. Drag to pan and scroll to zoom around the pointer.
- Press `F` to search. Select a destination and click **Navigate** or press `R` to start a route.
  Choose **Add pin** to save the location.
- Open **Drawing** and select **Draw** to sketch by dragging, or **Ruler** to measure between clicks.
  Press `Esc` to finish.
- Hover over a vehicle to see its name. Hover over the minimap to reveal its controls.
  Drag the upper-left handle to move it or the lower-right handle to resize it.
- Open **Layers** to choose which markers and overlays appear on both maps.

Both maps require the sandbox option `AllowWorldMap`. The separate `AllowMiniMap` option has no effect on BetterMap.

## 📸 Demo

<p align="center">
    <img src="./assets/demo-world-map.png" alt="BetterMap world map with a route along Wood Street and a saved Home pin" width="960">
</p>

<p align="center">
    <img src="./assets/demo-minimap.png" alt="Round BetterMap minimap with move and resize handles and the hover toolbar" width="242">
</p>

## 📦 Dependencies

- [Avrix Loader](https://github.com/Brov3r/Avrix) `2.7.1+`
- [Avrix API](https://github.com/Brov3r/AvrixPlugins/releases) `1.7.1+`
- Project Zomboid Build `42.23+`
- Java `25` (provided by the Avrix runtime)

## 🔨 Build

Run the following command from the monorepo root.

```powershell
.\gradlew.bat :avrix-client:bettermap:build
```

The plugin JAR is written to `avrix-client/bettermap/build/libs/bettermap-1.0.0.jar`.
Avrix Loader, Avrix API, and Project Zomboid are supplied at runtime.

## ⚖️ License

This project is licensed under the [MIT License](./LICENSE).
