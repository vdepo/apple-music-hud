# apple-music-hud — PROJECT_CONTEXT

## Stack & State (2026-12-29)
- **Repo:** `/Users/depo/Desktop/apple-music-hud` → https://github.com/vdepo/apple-music-hud (public, `main` @ `cee65c6`, author `depo`, MIT).
- **Release:** `v1.0.0` published (`apple-music-hud-mc26.1.2-1.0.0.jar`).
- **Stack:** Standalone Fabric client mod (`applemusichud`), MC `26.1.2` (`~26.1`), Java `>=25`, Fabric Loader `>=0.20.0`, Fabric API + native OS helpers (0 OpenGL calls, no VulkanMod dep, ~0% CPU idle).
- **0-token check:** `./check.sh` (OpenGL grep, secrets grep, `compileJava`).
- **Build & test:** `./gradlew build --no-daemon` (runs JUnit `SpotifyServiceTest`, compiles macOS/Linux/Windows helpers when tools/OS match).
- **Fragile zones:** `src/main/swift/apple-music-helper.swift` (macOS AppleScript protocol, 0.0% CPU idle), `MusicHudRenderer.java` (0 OpenGL calls / no per-frame scissor).

## Done Criteria (DoD)
- `./check.sh` exits `0` and `./gradlew build --no-daemon` passes (including JUnit tests).
- Do not modify `~/Desktop/mineoptimize`.
- Never commit/push without explicit user ok.

## Current Status (Pushed to `main` @ `cee65c6`)
- **Cross-platform foundation:** `MusicPoller.java` (`Platform` / `HelperSpec` + `LibrarySource`), `build.gradle` (conditional macOS Swift, Linux Go `amd64`/`arm64`, Windows Rust SMTC), `.github/workflows/ci.yml` (green on `ubuntu-latest` w/ live `dbus-run-session` test + `windows-latest` + `macos-latest`).
- **Universal Release CI:** `.github/workflows/release.yml` (parallel builds on macOS/Linux/Windows → single universal JAR w/ all 4 binaries + auto GitHub Release on `v*` tags or manual dispatch).
- **Linux MPRIS helper:** `src/main/go/linux-media-helper/` (`main.go`, `main_test.go`, `go test` green).
- **Windows SMTC helper:** `src/main/rust/windows-media-helper/` (`src/main.rs`, `src/win_smtc.rs`, `src/protocol.rs`, `cargo test` green).
- **Spotify library backend:** `SpotifyConfig.java`, `SpotifyService.java` (OAuth PKCE `http://127.0.0.1:28473/callback`, playlists/albums/saved tracks, covers, playback, volume), `SpotifyServiceTest.java` (mock HTTP server test green).
- **YouTube Music & SoundCloud browser bridge (uncommitted):** `BrowserBridgeConfig.java`, `BrowserBridgeService.java` (loopback `127.0.0.1:28474`, `X-Bridge-Token` auth, `/health`, `/v1/sync`, event-driven long-poll `/v1/commands`, `/v1/disconnect`), `BrowserBridgeServiceTest.java`, `MusicPoller.java` + `MusicLibraryScreen.java` (4-source switcher on macOS / 3-source on Linux & Windows), and MV3 extension in `browser-extension/` (`manifest.json`, `background.js`, `popup.*`, `content/{common,ytmusic,soundcloud}.js`).

## Next Steps
1. **Live test & refine browser extension:** verify YouTube Music & SoundCloud DOM selectors live in browser, commit & push when ready.
2. **Multi-version MC:** port & test compatibility across `26.1.2` – `26.4.1+`.
3. **HUD config & polish:** position/scale/auto-hide config (0 OpenGL calls).
4. **Release v1.1.0-beta.1:** tag & run `release.yml` for universal macOS/Linux/Windows JAR + Modrinth upload.
