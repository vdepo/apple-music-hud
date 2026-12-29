# Apple Music HUD

**🇬🇧 English** · [🇷🇺 Русский](#ru)

A lightweight, client-side **Fabric** mod for **Minecraft 1.16.5 – 26.1.2** on **macOS, Linux, and Windows** that shows the currently playing track in the top-left corner and lets you browse your library inside the game.

Supports **Apple Music** (macOS), **Spotify** (OAuth PKCE), **YouTube Music**, and **SoundCloud** (local browser bridge), plus system media sessions on Linux (**MPRIS / D-Bus**) and Windows (**SMTC**).

Designed to be **independent** (no dependency on VulkanMod or any other mod beyond Fabric API) and **VulkanMod-safe** (zero direct OpenGL calls). Idle CPU usage of the helper process is **~0%** — event-driven, no background polling loops.

> [!NOTE]
> **Platform testing status:** `v1.1.0-beta.2` is tested and working on **macOS** (Apple Silicon & universal `arm64 + x86_64` helper). **Linux** and **Windows** builds pass CI and automated checks, but have **not yet been manually tested** on real Linux/Windows machines. If you run into any issue on Linux or Windows, please open an issue or ping me on Telegram!

## Screenshots / Скриншоты

| Mini-player HUD / Мини-плеер | In-game Library & Volume / Библиотека и громкость |
| :---: | :---: |
| ![Mini-player HUD](docs/screenshots/hud.jpg) | ![In-game Library](docs/screenshots/library.jpg) |

<a id="ru"></a>
<details>
<summary><strong>🇷🇺 Читать на русском (раскрывается прямо здесь)</strong></summary>

<br>

Лёгкий клиентский **Fabric**-мод для **Minecraft 1.16.5 – 26.1.2** на **macOS, Linux и Windows**, который показывает текущий трек в левом верхнем углу экрана и позволяет управлять библиотекой прямо внутри игры.

Поддерживает **Apple Music** (macOS), **Spotify** (OAuth PKCE), **YouTube Music** и **SoundCloud** (локальный мост к браузеру), а также системные медиасессии на Linux (**MPRIS / D-Bus**) и Windows (**SMTC**).

Мод **независимый** (не требует VulkanMod или других модов, кроме Fabric API) и **безопасен для VulkanMod** (нет прямых вызовов OpenGL). В простое хелпер потребляет **~0% CPU** — событийная архитектура без постоянного опроса в фоне.

> [!NOTE]
> **Статус тестирования:** `v1.1.0-beta.2` проверен и работает на **macOS** (универсальный хелпер `arm64 + x86_64`). Сборки под **Linux** и **Windows** зелёные в CI и проходят автопроверки, но **вручную на реальных Windows и Linux пока не тестировались**. Если найдёшь баг — пиши в Issues или Telegram!

### Возможности

- **Мини-плеер слева сверху** в стиле ванильного оповещения о музыке: обложка, название, артист, таймер `текущее / всего`, тонкий прогресс-бар.
- **Кнопки при наведении** (`⏮` `▶/❚❚` `⏭`) на любом экране, где есть курсор.
- **Одна кнопка — 3 режима:** `Скрыт` → `Мини-плеер` → `Библиотека` → `Скрыт`.
- **4 источника музыки** (переключатель в шапке библиотеки):
  - **Apple Music (`Music.app`)** — на macOS
  - **Spotify** — через OAuth PKCE
  - **YouTube Music** и **SoundCloud** — через MV3-расширение (`browser-extension/`) и локальный loopback-мост `127.0.0.1:28474`
- **Меню библиотеки внутри игры:**
  - 3 вкладки: **Плейлисты** | **Альбомы** | **Треки**
  - Мгновенный поиск по названию, артисту и альбому
  - Play / Shuffle и ленивая подгрузка обложек `20×20`
  - **Ползунок громкости** (кнопка mute/unmute, клик/перетаскивание, колёсико мыши `±5%`)
  - **Ползунок перемотки трека (scrubbing/seek)** в футере полноэкранного режима — клик или перетаскивание с плавным превью времени (macOS, Linux MPRIS, Windows SMTC)
  - Запоминает вкладку, выбранный плейлист/альбом, поиск и прокрутку при закрытии меню
  - Кнопка **«Запустить Apple Music»**, если приложение закрыто (macOS)
- **Нативные хелперы под каждую ОС (в одном универсальном `.jar`):**
  - **macOS:** событийный Swift-хелпер (`arm64 + x86_64`, `DistributedNotificationCenter` + AppleScript)
  - **Linux:** Go-хелпер (`amd64` / `arm64`, **MPRIS / D-Bus**) — *не тестировался вручную*
  - **Windows:** Rust-хелпер (**SMTC**) — *не тестировался вручную*

### Поддерживаемые версии

| Minecraft | Java | Fabric Loader | Зависимость | Файл релиза (`v1.1.0-beta.2`) |
| :---: | :---: | :---: | :---: | :--- |
| `26.1.2` (`~26.1`) | `>=25` | `>=0.20.0` | Fabric API | `apple-music-hud-mc26.1.2-1.1.0-beta.2.jar` |
| `1.21.11` | `>=21` | `>=0.18.0` | Fabric API | `apple-music-hud-mc1.21.11-1.1.0-beta.2.jar` |
| `1.21.4` | `>=21` | `>=0.16.0` | Fabric API | `apple-music-hud-mc1.21.4-1.1.0-beta.2.jar` |
| `1.20.4` | `>=17` | `>=0.15.0` | Fabric API | `apple-music-hud-mc1.20.4-1.1.0-beta.2.jar` |
| `1.19.4` | `>=17` | `>=0.14.0` | Fabric API | `apple-music-hud-mc1.19.4-1.1.0-beta.2.jar` |
| `1.18.2` | `>=17` | `>=0.14.0` | Fabric API | `apple-music-hud-mc1.18.2-1.1.0-beta.2.jar` |
| `1.16.5` | `>=8` | `>=0.12.0` | Fabric API (`fabric`) | `apple-music-hud-mc1.16.5-1.1.0-beta.2.jar` |

> Каждый `.jar` содержит нативные хелперы сразу для **macOS, Linux и Windows**. VulkanMod не обязателен — мод работает и с ним, и без него.

### Установка

1. Скачай `.jar` под свою версию Minecraft из [Releases](https://github.com/vdepo/apple-music-hud/releases/tag/v1.1.0-beta.2) или с [Modrinth](https://modrinth.com/mod/apple-music-hud) *(страница пока на рассмотрении)*.
2. Положи `.jar` в папку `mods/` своего профиля Minecraft (вместе с подходящим **Fabric API**).
3. На **macOS** при первом запуске система может запросить доступ к управлению **Music** — нажми **Разрешить**.
4. *(Опционально)* Для **YouTube Music** и **SoundCloud** установи расширение из папки [`browser-extension/`](browser-extension/README.md) и вставь токен из `config/applemusichud-bridge.json`.

### Управление

- Клавиша переключения настраивается в **Настройки → Управление → Назначение клавиш** (`Apple Music HUD`).
  - Цикл: `Скрыт` → `Мини-плеер` → `Библиотека` → `Скрыт`.
  - `Esc` из библиотеки возвращает в мини-плеер.

### Сборка из исходников

```bash
./gradlew build --no-daemon
```

### Статус и планы (Roadmap)

- [x] **Кроссплатформенность:** универсальный macOS-хелпер (`arm64 + x86_64`), Linux (**MPRIS / D-Bus**) и Windows (**SMTC**).
- [x] **Поддержка версий Minecraft:** `1.16.5`, `1.18.2`, `1.19.4`, `1.20.4`, `1.21.4`, `1.21.11`, `26.1.2`.
- [x] **Источники:** Apple Music, Spotify (OAuth PKCE), YouTube Music и SoundCloud (browser bridge).
- [x] **Публикация на [Modrinth](https://modrinth.com/mod/apple-music-hud)** *(на рассмотрении)*.
- [ ] **Ручное тестирование и фиксы** на реальных Linux и Windows.
- [ ] **Дальнейшая оптимизация** и переход с `beta` на стабильный `1.1.0`.

### Баг-репорты и связь

Нашёл баг или есть идея? Особенно полезны отчёты с **Linux** и **Windows**!

- **Telegram (отвечаю быстрее всего):** [@v_depo](https://t.me/v_depo)
- **GitHub Issues:** создай тикет по [шаблону баг-репорта](.github/ISSUE_TEMPLATE/bug_report.md) и приложи версию MC, ОС (macOS / Linux / Windows) и `latest.log`.

</details>

---

## Features

- **Top-left Now Playing HUD** styled after the vanilla Music Toast: album cover, title, artist, elapsed / total time, thin progress bar.
- **Hover controls** (`⏮` `▶/❚❚` `⏭`) on any screen where the cursor is visible.
- **Single-keybind 3-state cycle:** `Hidden` → `Mini-player` → `Library Screen` → `Hidden`.
- **4 media sources** (switchable in the library header):
  - **Apple Music (`Music.app`)** — macOS
  - **Spotify** — via OAuth PKCE
  - **YouTube Music** & **SoundCloud** — via the bundled MV3 extension ([`browser-extension/`](browser-extension/README.md)) and local loopback bridge (`127.0.0.1:28474`)
- **In-game Library Screen:**
  - 3 tabs: **Playlists** | **Albums** | **Songs**
  - Instant search by title, artist, or album
  - Play / Shuffle and lazy-loaded `20×20` album cover icons
  - **Volume slider** (mute/unmute icon, click/drag, mouse wheel `±5%`)
  - **Interactive track scrubber (seek)** in the fullscreen footer — click or drag with smooth live time preview (macOS, Linux MPRIS, Windows SMTC)
  - Remembers your last tab, selected playlist/album, search query, and scroll position
  - Quick **"Launch Apple Music"** button when `Music.app` is closed (macOS)
- **Native OS helpers bundled in every JAR:**
  - **macOS:** event-driven Swift helper (`arm64 + x86_64`, `DistributedNotificationCenter` + pre-compiled AppleScript)
  - **Linux:** Go helper (`amd64` / `arm64`, **MPRIS / D-Bus**) — *not manually tested yet*
  - **Windows:** Rust helper (**SMTC**) — *not manually tested yet*

## Supported Versions

| Minecraft | Java | Fabric Loader | Dependency | Release JAR (`v1.1.0-beta.2`) |
| :---: | :---: | :---: | :---: | :--- |
| `26.1.2` (`~26.1`) | `>=25` | `>=0.20.0` | Fabric API | `apple-music-hud-mc26.1.2-1.1.0-beta.2.jar` |
| `1.21.11` | `>=21` | `>=0.18.0` | Fabric API | `apple-music-hud-mc1.21.11-1.1.0-beta.2.jar` |
| `1.21.4` | `>=21` | `>=0.16.0` | Fabric API | `apple-music-hud-mc1.21.4-1.1.0-beta.2.jar` |
| `1.20.4` | `>=17` | `>=0.15.0` | Fabric API | `apple-music-hud-mc1.20.4-1.1.0-beta.2.jar` |
| `1.19.4` | `>=17` | `>=0.14.0` | Fabric API | `apple-music-hud-mc1.19.4-1.1.0-beta.2.jar` |
| `1.18.2` | `>=17` | `>=0.14.0` | Fabric API | `apple-music-hud-mc1.18.2-1.1.0-beta.2.jar` |
| `1.16.5` | `>=8` | `>=0.12.0` | Fabric API (`fabric`) | `apple-music-hud-mc1.16.5-1.1.0-beta.2.jar` |

> Each JAR bundles native helpers for **macOS, Linux, and Windows**. No VulkanMod required — works both with and without VulkanMod.

## Installation

1. Download the JAR for your Minecraft version from [Releases](https://github.com/vdepo/apple-music-hud/releases/tag/v1.1.0-beta.2) or [Modrinth](https://modrinth.com/mod/apple-music-hud) *(currently under review)*.
2. Drop the `.jar` into your Minecraft `mods/` folder (along with matching **Fabric API**).
3. On **macOS**, grant permission for the helper to control **Music** when prompted.
4. *(Optional)* For **YouTube Music** and **SoundCloud**, load the unpacked extension from [`browser-extension/`](browser-extension/README.md) and paste the token from `config/applemusichud-bridge.json`.

## Controls

- Default toggle keybind: check **Options → Controls → Key Binds** (`Apple Music HUD`).
  - Cycles: `Hidden` → `Mini-player` → `Library` → `Hidden`.
  - Pressing `Esc` in the Library returns to the Mini-player.

## Build from Source

```bash
./gradlew build --no-daemon
```

## Roadmap

- [x] **Cross-platform support:** universal macOS helper (`arm64 + x86_64`), Linux (**MPRIS / D-Bus**), and Windows (**SMTC**).
- [x] **Multi-version Minecraft support:** `1.16.5`, `1.18.2`, `1.19.4`, `1.20.4`, `1.21.4`, `1.21.11`, `26.1.2`.
- [x] **Media sources:** Apple Music, Spotify (OAuth PKCE), YouTube Music, and SoundCloud (browser bridge).
- [x] **[Modrinth](https://modrinth.com/mod/apple-music-hud) submission** *(under review)*.
- [ ] **Real-hardware testing & fixes** on Linux and Windows.
- [ ] **Further optimization** and stable `1.1.0` release.

## Bug Reports & Contact

Found a bug or have a suggestion? Reports from **Linux** and **Windows** are especially welcome!

- **Telegram (fastest reply):** [@v_depo](https://t.me/v_depo)
- **GitHub Issues:** open an issue using the [bug report template](.github/ISSUE_TEMPLATE/bug_report.md) and attach your Minecraft version, OS (macOS / Linux / Windows), and `latest.log` if possible.

## License

[MIT](LICENSE) © 2026 depo
