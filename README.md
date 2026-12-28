# Apple Music HUD

**English** | [Русский](README.ru.md)

A lightweight, client-side **Fabric** mod for Minecraft **26.1.2** (macOS) that shows the currently playing **Apple Music (`Music.app`)** track in the top-left corner and lets you browse your library inside the game.

Designed to be **independent** (no dependency on VulkanMod or any other mod beyond Fabric API) and **VulkanMod-safe** (zero direct OpenGL calls). Idle CPU usage of the helper process is **0.0%** — no background polling loops.

## Screenshots

| Mini-player HUD | In-game Library & Volume Slider |
| :---: | :---: |
| ![Mini-player HUD](docs/screenshots/hud.jpg) | ![In-game Library](docs/screenshots/library.jpg) |

## Features

- **Top-left Now Playing HUD** styled after the vanilla Music Toast: album cover, title, artist, elapsed / total time, thin progress bar.
- **Hover controls** (`⏮` `▶/❚❚` `⏭`) on any screen where the cursor is visible.
- **Single-keybind 3-state cycle:** `Hidden` → `Mini-player` → `Library Screen` → `Hidden`.
- **In-game Library Screen:**
  - 3 tabs: **Playlists** | **Albums** | **Songs**
  - Instant search by title, artist, or album
  - Play / Shuffle and lazy-loaded `20×20` album cover icons
  - **Volume slider** for `Music.app` (mute/unmute icon, click/drag, mouse wheel `±5%`)
  - Remembers your last tab, selected playlist/album, search query, and scroll position
  - Quick **"Launch Apple Music"** button when `Music.app` is closed
- **Native macOS integration:** event-driven Swift helper (`apple-music-helper`) using `DistributedNotificationCenter` + pre-compiled AppleScript.

## Requirements

- **OS:** macOS (tested on Apple Silicon)
- **Minecraft:** `26.1.2` (`~26.1`)
- **Fabric Loader:** `>=0.20.0`
- **Fabric API:** matching `26.1.2`
- **Java:** `>=25`

> No VulkanMod required — works both with and without VulkanMod.

## Installation

1. Download `apple-music-hud-mc26.1.2-1.0.0.jar` from **Releases** (or build it locally with `./gradlew build`).
2. Drop the `.jar` into your Minecraft `mods/` folder.
3. On first launch, macOS may ask permission for the helper to control **Music** — click **Allow**.

## Controls

- Default toggle keybind: check **Options → Controls → Key Binds** (`Apple Music HUD`).
  - Cycles: `Hidden` → `Mini-player` → `Library` → `Hidden`.
  - Pressing `Esc` in the Library returns to the Mini-player.

## Build from Source

```bash
./gradlew build
```

The built jar will appear in `build/libs/`.

## Roadmap

- [ ] **Cross-platform support:** Windows (**SMTC**) and Linux (**MPRIS / D-Bus**) backends for Spotify, YouTube Music, SoundCloud, Apple Music, and browser media sessions.
- [ ] **More Minecraft versions:** expand support across `26.1.2` – `26.4.1`.
- [ ] **Further optimization:** keep resource usage near `0%` CPU / minimal RAM on all supported operating systems.
- [ ] **Modrinth release** with screenshots and demo GIF.

## Bug Reports & Contact

Found a bug or have a suggestion?

- **Telegram (fastest reply):** [@v_depo](https://t.me/v_depo)
- **GitHub Issues:** open an issue using the [bug report template](.github/ISSUE_TEMPLATE/bug_report.md) and attach your Minecraft version, macOS version, and `latest.log` if possible.

## License

[MIT](LICENSE) © 2026 depo
