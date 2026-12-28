# apple-music-hud — PROJECT_CONTEXT

## Stack & State (2026-12-28)
- **Repo:** `/Users/depo/Desktop/apple-music-hud` → https://github.com/vdepo/apple-music-hud (public, `main`, author `depo`, Telegram `@v_depo`, MIT).
- **Release:** `v1.0.0` published with `apple-music-hud-mc26.1.2-1.0.0.jar` (`115K`).
- **Stack:** Fabric client mod (`applemusichud`), Minecraft `26.1.2` (`~26.1`), Java `>=25`, Fabric Loader `>=0.20.0`, Fabric API + native Swift helper (`src/main/swift/apple-music-helper.swift`). **Standalone** (no VulkanMod dependency, 0 OpenGL calls).
- **0-token check:** `./check.sh` (OpenGL grep, secrets grep, `compileJava`).
- **Build & deploy:** `./gradlew build --no-daemon` → `build/libs/apple-music-hud-mc26.1.2-1.0.0.jar` → Modrinth profile `26.1.2 1.0.0/mods/`.
- **Fragile zones:** `src/main/swift/apple-music-helper.swift` (stdin/stdout protocol, `normalizePersistentId`, `albumQueue`, 0.0% CPU idle), `MusicHudRenderer.java` (no direct OpenGL / no per-frame scissor).

## Done Criteria (DoD)
- `./check.sh` exits `0` (0 direct OpenGL calls, 0 secrets, `compileJava` green).
- Full `./gradlew build --no-daemon` succeeds cleanly.
- Do not modify `~/Desktop/mineoptimize`.

## Status (Published v1.0.0, Tested & Working)
- Top-left HUD (cover, title, artist, elapsed/total timer, progress bar, hover `⏮ ▶/❚❚ ⏭`).
- 3-state keybind cycle: `Hidden` → `Mini-player` → `Library` → `Hidden`.
- Library: `Плейлисты | Альбомы | Треки`, search by title/artist/album, Play/Shuffle, `20×20` covers, persistent state, volume slider, Launch Apple Music button.
- GitHub docs: `README.md` (EN + inline `<details>` RU switcher + screenshots in `docs/screenshots/`), `README.ru.md`, `LICENSE` (MIT), `.github/ISSUE_TEMPLATE/bug_report.md`.
- Economy setup: `.geminiignore`, `.agents/rules/effort-router.md` (gitignored), `./check.sh`.

## Next Steps (Tomorrow / New Chats)
1. **Modrinth release:** upload `v1.0.0` JAR, description (EN), tags (`HUD`, `Fabric`, `Utility`), screenshots (`docs/screenshots/hud.jpg`, `library.jpg`), demo GIF.
2. **Promotion / distribution (no friends w/ Mac needed):**
   - Add GitHub Topics: `minecraft`, `fabric`, `macos`, `apple-music`, `vulkanmod`, `minecraft-mod`, `hud`.
   - Reddit posts w/ 2 screenshots + GitHub/Modrinth link: `r/macgaming`, `r/fabricmc`, `r/Minecraft` (`r/feedthebeast`).
   - Discord `#showcase`: VulkanMod Discord, Fabric Discord, RU MC/tech chats.
3. **Cross-platform (`MediaBackend`):** shared stdin/stdout protocol across OS helpers:
   - macOS → existing Swift helper (full Apple Music library + volume).
   - Linux → MPRIS D-Bus helper (test in Docker/OrbStack + GitHub Actions `ubuntu-latest` w/ `dbus-run-session`).
   - Windows → SMTC helper (compile via GitHub Actions `windows-latest`, release as `beta` for community testing).
   - Covers Spotify, YouTube Music, SoundCloud, Apple Music, browser media sessions.
4. **Multi-version MC:** port & test compatibility across `26.1.2` – `26.4.1` (and newer versions).
5. **Cross-OS optimization:** measure & keep helper CPU near `0%` and low RAM on macOS, Linux, and Windows.
