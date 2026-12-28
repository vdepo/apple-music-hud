# apple-music-hud — PROJECT_CONTEXT

## Stack & State (2026-12-28)
- **Repo:** `/Users/depo/Desktop/apple-music-hud` → `https://github.com/vdepo/apple-music-hud` (author `depo`, Telegram `@v_depo`, MIT).
- **Stack:** Fabric client mod (`applemusichud`), Minecraft `26.1.2` (`~26.1`), Java `>=25`, Fabric Loader `>=0.20.0`, Fabric API + native Swift helper (`src/main/swift/apple-music-helper.swift`). **Standalone** (no VulkanMod dependency, 0 OpenGL calls).
- **0-token check:** `./check.sh` (OpenGL grep, secrets grep, `compileJava`).
- **Build & deploy:** `./gradlew build --no-daemon` → `build/libs/apple-music-hud-mc26.1.2-1.0.0.jar` (`115K`) → Modrinth profile `26.1.2 1.0.0/mods/`.
- **Fragile zones:** `src/main/swift/apple-music-helper.swift` (stdin/stdout protocol, `normalizePersistentId`, `albumQueue`, 0.0% CPU idle), `MusicHudRenderer.java` (no direct OpenGL / no per-frame scissor).

## Done Criteria (DoD)
- `./check.sh` exits `0` (0 direct OpenGL calls, 0 secrets, `compileJava` green).
- Full `./gradlew build --no-daemon` succeeds cleanly.
- Do not modify `~/Desktop/mineoptimize`.

## Status (Tested & Working)
- Top-left HUD (cover, title, artist, elapsed/total timer, progress bar, hover `⏮ ▶/❚❚ ⏭`).
- 3-state keybind cycle: `Hidden` → `Mini-player` → `Library` → `Hidden`.
- Library: `Плейлисты | Альбомы | Треки`, search by title/artist/album, Play/Shuffle, `20×20` covers, persistent state, volume slider, Launch Apple Music button.
- Docs ready: `README.md` (EN), `README.ru.md` (RU), `LICENSE` (MIT), `.github/ISSUE_TEMPLATE/bug_report.md`.

## Next Steps (Tomorrow / New Chats)
1. **Cross-platform (`MediaBackend`):** shared stdin/stdout protocol across OS helpers:
   - macOS → current Swift helper (full Apple Music library + volume).
   - Linux → MPRIS D-Bus helper (testable in Docker/OrbStack + GitHub Actions `ubuntu-latest`).
   - Windows → SMTC helper (compile via GitHub Actions `windows-latest`, release as `beta`).
   - Covers Spotify, YouTube Music, SoundCloud, Apple Music, browser players.
2. **Multi-version MC:** expand & test `26.1.2` – `26.4.1`.
3. **Cross-OS optimization:** keep helper CPU near `0%` and low RAM on all OSes.
4. **Modrinth release:** upload JAR + screenshots + demo GIF.
