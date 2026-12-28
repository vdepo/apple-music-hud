(() => {
  const PROVIDER = "youtube_music";
  const B = window.AppleMusicHudBridge;
  if (!B) return;

  function getVideo() {
    return document.querySelector("video.html5-main-video, video");
  }

  function extractVideoIdFromUrl(href) {
    if (!href) return "";
    try {
      const u = new URL(href, location.origin);
      return u.searchParams.get("v") || "";
    } catch (_) {
      return "";
    }
  }

  function extractListIdFromUrl(href) {
    if (!href) return "";
    try {
      const u = new URL(href, location.origin);
      if (u.searchParams.get("list")) return u.searchParams.get("list");
      const m = u.pathname.match(/\/browse\/(VL[A-Za-z0-9_-]+)/);
      if (m) return m[1].replace(/^VL/, "");
      return "";
    } catch (_) {
      return "";
    }
  }

  function readState() {
    const bar = document.querySelector("ytmusic-player-bar");
    const video = getVideo();
    const titleEl = bar && bar.querySelector(".title.style-scope.ytmusic-player-bar, .content-info-wrapper .title");
    const bylineEl = bar && bar.querySelector(".byline.style-scope.ytmusic-player-bar, .content-info-wrapper .byline");
    const imgEl = bar && bar.querySelector("img.image.style-scope.ytmusic-player-bar, .thumbnail-image-wrapper img");
    const title = titleEl ? titleEl.textContent.trim() : "";

    let artist = "";
    if (bylineEl) {
      const raw = bylineEl.textContent.trim();
      artist = raw.split("•")[0].trim();
    }

    const duration = video && Number.isFinite(video.duration) && video.duration > 0 ? video.duration : 0;
    const position = video && Number.isFinite(video.currentTime) ? video.currentTime : 0;
    const playing = video ? !video.paused && !video.ended : false;
    const volume = video ? Math.round((video.muted ? 0 : video.volume) * 100) : -1;
    const trackId = extractVideoIdFromUrl(location.href) || (title ? `${title}:${artist}` : "");
    const artworkUrl = imgEl && imgEl.src && imgEl.src.startsWith("http") ? imgEl.src : "";

    return {
      hasTrack: Boolean(title),
      playing,
      trackId,
      title,
      artist,
      durationSeconds: duration,
      positionSeconds: position,
      volume,
      artworkUrl
    };
  }

  function scrapePlaylists() {
    const found = [];
    const selectors = [
      "ytmusic-guide-entry-renderer a[href]",
      "ytmusic-two-row-item-renderer a[href*='list=']",
      "ytmusic-two-row-item-renderer a[href*='/browse/VL']"
    ];
    for (const a of document.querySelectorAll(selectors.join(","))) {
      const id = extractListIdFromUrl(a.href);
      const name = (a.getAttribute("title") || a.textContent || "").trim().split("\n")[0].trim();
      if (id && name) {
        found.push({ id, name });
      }
    }
    return B.dedupBy(found, (p) => p.id);
  }

  function scrapeAlbums() {
    const found = [];
    for (const card of document.querySelectorAll("ytmusic-two-row-item-renderer")) {
      const link = card.querySelector("a[href*='/browse/MPREb']");
      if (!link) continue;
      const titleEl = card.querySelector(".title");
      const subEl = card.querySelector(".subtitle");
      const imgEl = card.querySelector("img");
      const name = titleEl ? titleEl.textContent.trim() : "";
      const sub = subEl ? subEl.textContent.trim() : "";
      const artist = sub.includes("•") ? sub.split("•").pop().trim() : sub;
      const artworkUrl = imgEl && imgEl.src && imgEl.src.startsWith("http") ? imgEl.src : "";
      if (name) {
        found.push({ name, artist, artworkUrl });
      }
    }
    return B.dedupBy(found, (a) => a.name);
  }

  function scrapeVisibleTracks() {
    const tracks = [];
    const rows = document.querySelectorAll("ytmusic-responsive-list-item-renderer");
    let idx = 0;
    for (const row of rows) {
      const titleLink = row.querySelector(".title-column a, .title a");
      const titleEl = titleLink || row.querySelector(".title-column, .title");
      const title = titleEl ? titleEl.textContent.trim() : "";
      if (!title) continue;

      const flexCols = row.querySelectorAll(".secondary-flex-columns yt-formatted-string, .secondary-flex-columns a");
      const artist = flexCols[0] ? flexCols[0].textContent.trim() : "";
      const album = flexCols[1] ? flexCols[1].textContent.trim() : "";
      const durEl = row.querySelector(".fixed-columns yt-formatted-string, .duration");
      const durationSeconds = durEl ? B.parseDurationText(durEl.textContent) : 0;
      const imgEl = row.querySelector("img");
      const artworkUrl = imgEl && imgEl.src && imgEl.src.startsWith("http") ? imgEl.src : "";
      const vid = extractVideoIdFromUrl(titleLink ? titleLink.href : "");
      const id = vid || `row_${idx}_${title.slice(0, 24)}`;
      idx++;

      tracks.push({ id, title, artist, album, durationSeconds, artworkUrl });
    }
    return B.dedupBy(tracks, (t) => t.id);
  }

  function readLibrary() {
    const playlists = scrapePlaylists();
    const albums = scrapeAlbums();
    const visibleTracks = scrapeVisibleTracks();
    const playlistTracks = {};
    const albumTracks = {};

    const currentListId = extractListIdFromUrl(location.href);
    if (currentListId && visibleTracks.length) {
      playlistTracks[currentListId] = visibleTracks;
    }

    const headerTitleEl = document.querySelector("ytmusic-detail-header-renderer .title, ytmusic-responsive-header-renderer .title");
    const headerTitle = headerTitleEl ? headerTitleEl.textContent.trim() : "";
    if (!currentListId && headerTitle && visibleTracks.length) {
      albumTracks[headerTitle] = visibleTracks;
    }

    return {
      playlists,
      playlistTracks,
      albums,
      albumTracks,
      allTracks: visibleTracks
    };
  }

  function clickPlayOnRow(trackId) {
    const rows = document.querySelectorAll("ytmusic-responsive-list-item-renderer");
    let idx = 0;
    for (const row of rows) {
      const titleLink = row.querySelector(".title-column a, .title a");
      const titleEl = titleLink || row.querySelector(".title-column, .title");
      const title = titleEl ? titleEl.textContent.trim() : "";
      const vid = extractVideoIdFromUrl(titleLink ? titleLink.href : "");
      const id = vid || `row_${idx}_${title.slice(0, 24)}`;
      idx++;
      if (id === trackId) {
        const playBtn = row.querySelector("ytmusic-play-button-renderer, .play-button, a");
        if (playBtn) {
          playBtn.click();
          return true;
        }
      }
    }
    return false;
  }

  function handleCommand(cmd, pushLibrary) {
    const video = getVideo();
    switch (cmd.type) {
      case "playpause": {
        const btn = document.querySelector("#play-pause-button");
        if (btn) btn.click();
        else if (video) video.paused ? video.play() : video.pause();
        break;
      }
      case "next": {
        const btn = document.querySelector(".next-button");
        if (btn) btn.click();
        break;
      }
      case "prev": {
        const btn = document.querySelector(".previous-button");
        if (btn) btn.click();
        break;
      }
      case "set_volume": {
        if (video && typeof cmd.volume === "number") {
          const v = Math.max(0, Math.min(1, cmd.volume / 100));
          video.muted = v === 0;
          video.volume = v;
        }
        break;
      }
      case "play_track":
      case "play_library_track": {
        if (cmd.trackId && !clickPlayOnRow(cmd.trackId) && /^[A-Za-z0-9_-]{11}$/.test(cmd.trackId)) {
          const listPart = cmd.playlistId ? `&list=${encodeURIComponent(cmd.playlistId)}` : "";
          location.href = `https://music.youtube.com/watch?v=${encodeURIComponent(cmd.trackId)}${listPart}`;
        }
        break;
      }
      case "play_playlist": {
        if (cmd.playlistId) {
          const url = `https://music.youtube.com/playlist?list=${encodeURIComponent(cmd.playlistId)}`;
          if (location.href !== url) {
            location.href = url;
          } else {
            const btn = document.querySelector(
              cmd.shuffle
                ? "ytmusic-detail-header-renderer button[aria-label*='Shuffle'], ytmusic-responsive-header-renderer button[aria-label*='Shuffle']"
                : "ytmusic-detail-header-renderer ytmusic-play-button-renderer, ytmusic-responsive-header-renderer ytmusic-play-button-renderer"
            );
            if (btn) btn.click();
          }
        }
        break;
      }
      case "play_album": {
        if (cmd.albumName) {
          for (const card of document.querySelectorAll("ytmusic-two-row-item-renderer")) {
            const t = card.querySelector(".title");
            if (t && t.textContent.trim() === cmd.albumName) {
              const play = card.querySelector("ytmusic-play-button-renderer, a");
              if (play) play.click();
              break;
            }
          }
        }
        break;
      }
      case "refresh_playlists":
      case "refresh_playlist_tracks":
      case "refresh_albums":
      case "refresh_album_tracks":
      case "refresh_all_tracks": {
        pushLibrary();
        break;
      }
      default:
        break;
    }
  }

  B.startBridgeClient({
    provider: PROVIDER,
    readState,
    readLibrary,
    handleCommand
  });
})();
