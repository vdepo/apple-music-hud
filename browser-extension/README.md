# Apple Music HUD — Browser Bridge Extension (MV3)

Connects **YouTube Music** (`music.youtube.com`) and **SoundCloud** (`soundcloud.com`) tabs to the `apple-music-hud` Minecraft mod on macOS, Linux, and Windows via a local loopback bridge (`http://127.0.0.1:28474`).

## Install (Chrome / Edge / Brave / Chromium)
1. Launch Minecraft once with `apple-music-hud` so it creates `config/applemusichud-bridge.json` with your random `token`.
2. Open `chrome://extensions` (or `edge://extensions` / `brave://extensions`), enable **Developer mode**, click **Load unpacked**, and select this `browser-extension/` folder.
3. Click the **Apple Music HUD Bridge** extension icon, paste `token` from `config/applemusichud-bridge.json`, click **Save**, then open `music.youtube.com` or `soundcloud.com`.

## Notes
- Uses event-driven long-polling (`GET /v1/commands?waitMs=15000`), so idle CPU is ~0%.
- All traffic stays on `127.0.0.1` and requires the `X-Bridge-Token` header.
- In Minecraft, open the library screen and click the source switcher in the top header to cycle between `Apple Music` (macOS), `Spotify`, `YT Music`, and `SoundCloud`.
