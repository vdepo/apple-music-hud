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

## Current Status (`main` — multi-version `:core` + 6 MC targets)
- **Cross-platform foundation:** `core/src/main/java/com/applemusichud/MusicPoller.java` (`Platform` / `HelperSpec` + 4-source `LibrarySource`), `build.gradle` (conditional macOS Swift, Linux Go `amd64`/`arm64`, Windows Rust SMTC), `.github/workflows/ci.yml` + `release.yml` (green on macOS/Linux/Windows).
- **Multi-version core & adapters:** `:core` (`--release 8`, 0 MC/Fabric deps, `SimpleHttp`, `HudConfig`, JUnit tests) + 7 Fabric targets sharing `:core`, `src/main/resources/assets`, `build/generated-native`: root `mc26.1.2` (Java 25), `mc-1.21.11` (Java 21), `mc-1.21.4` (Java 21), `mc-1.20.4` (Java 17), `mc-1.19.4` (Java 17), `mc-1.18.2` (Java 17), `mc-1.16.5` (Java 8). `ci.yml` and `release.yml` cover all JARs; `./check.sh` & `./gradlew build --no-daemon` green.
- **YouTube Music & SoundCloud browser bridge (pushed @ `7c11669`):** loopback `127.0.0.1:28474`, `X-Bridge-Token`, `/health`, `/v1/sync`, long-poll `/v1/commands`, `/v1/disconnect` + MV3 extension in `browser-extension/`.

## Next Steps
1. **Commit & Release `v1.1.0-beta.1`:** commit `HudConfig` + Java 8 `:core` + `mc-1.16.5`, push `main`, verify CI, then tag `v1.1.0-beta.1` to trigger `release.yml` (7 universal 3-OS JARs).
2. **Future MC `26.4.x`:** add thin adapter over `:core` when available.
