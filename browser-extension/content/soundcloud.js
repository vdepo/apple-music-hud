(() => {
  const PROVIDER = "soundcloud";
  const B = window.AppleMusicHudBridge;
  if (!B) return;

  function readState() {
    const controls = document.querySelector(".playControls");
    const playBtn = controls && controls.querySelector(".playControl");
    const titleEl = controls && controls.querySelector(".playbackSoundBadge__titleLink");
    const artistEl = controls && controls.querySelector(".playbackSoundBadge__lightLink");
    const passedEl = controls && controls.querySelector(".playbackTimeline__timePassed span:last-child");
    const durEl = controls && controls.querySelector(".playbackTimeline__duration span:last-child");
    const artEl = controls && controls.querySelector(".playbackSoundBadge__avatar span.sc-artwork");
    const volSlider = controls && controls.querySelector(".volume__sliderWrapper");

    const title = titleEl ? (titleEl.getAttribute("title") || titleEl.textContent || "").trim() : "";
    const artist = artistEl ? (artistEl.getAttribute("title") || artistEl.textContent || "").trim() : "";
    const trackId = titleEl && titleEl.getAttribute("href") ? titleEl.getAttribute("href") : (title ? `${title}:${artist}` : "");
    const playing = Boolean(playBtn && playBtn.classList.contains("playing"));
    const positionSeconds = passedEl ? B.parseDurationText(passedEl.textContent) : 0;
    const durationSeconds = durEl ? B.parseDurationText(durEl.textContent) : 0;
    const artworkUrl = B.extractCssUrl(artEl);

    let volume = -1;
    if (volSlider && volSlider.hasAttribute("aria-valuenow")) {
      const val = parseFloat(volSlider.getAttribute("aria-valuenow"));
      if (Number.isFinite(val)) {
        volume = Math.round(val <= 1 ? val * 100 : val);
      }
    }

    return {
      hasTrack: Boolean(title),
      playing,
      trackId,
      title,
      artist,
      durationSeconds,
      positionSeconds,
      volume,
      artworkUrl
    };
  }

  function scrapePlaylists() {
    const found = [];
    for (const a of document.querySelectorAll("a[href*='/sets/']")) {
      const href = a.getAttribute("href") || "";
      if (!href.startsWith("/")) continue;
      const name = (a.getAttribute("title") || a.textContent || "").trim().split("\n")[0].trim();
      if (name && name.length < 120) {
        found.push({ id: href, name });
      }
    }
    return B.dedupBy(found, (p) => p.id);
  }

  function scrapeAlbums() {
    const found = [];
    if (location.pathname.includes("/albums")) {
      for (const tile of document.querySelectorAll(".playableTile, .badgeList__item")) {
        const titleLink = tile.querySelector(".playableTile__heading, a[href*='/sets/']");
        const artistLink = tile.querySelector(".playableTile__usernameHeading");
        const artEl = tile.querySelector("span.sc-artwork");
        const name = titleLink ? titleLink.textContent.trim() : "";
        const artist = artistLink ? artistLink.textContent.trim() : "";
        const artworkUrl = B.extractCssUrl(artEl);
        if (name) {
          found.push({ name, artist, artworkUrl });
        }
      }
    }
    return B.dedupBy(found, (a) => a.name);
  }

  function scrapeTracks() {
    const tracks = [];
    const items = document.querySelectorAll(".soundList__item, .trackItem, .compactTrackList__item, .playableTile");
    for (const item of items) {
      const titleLink = item.querySelector(".soundTitle__title, .trackItem__trackTitle, .compactTrackList__trackTitle, .playableTile__heading");
      if (!titleLink) continue;
      const href = titleLink.getAttribute("href") || "";
      if (href.includes("/sets/")) continue;
      const title = titleLink.textContent.trim();
      if (!title) continue;

      const artistEl = item.querySelector(".soundTitle__username, .trackItem__username, .compactTrackList__username, .playableTile__usernameHeading");
      const artist = artistEl ? artistEl.textContent.trim() : "";
      const artEl = item.querySelector("span.sc-artwork");
      const artworkUrl = B.extractCssUrl(artEl);
      const id = href || `sc_${title}_${artist}`;

      tracks.push({ id, title, artist, album: "", durationSeconds: 0, artworkUrl });
    }
    return B.dedupBy(tracks, (t) => t.id);
  }

  function readLibrary() {
    const playlists = scrapePlaylists();
    const albums = scrapeAlbums();
    const tracks = scrapeTracks();
    const playlistTracks = {};
    const albumTracks = {};

    if (location.pathname.includes("/sets/") && tracks.length) {
      playlistTracks[location.pathname] = tracks;
      const titleEl = document.querySelector(".soundTitle__title");
      const title = titleEl ? titleEl.textContent.trim() : "";
      if (title) {
        albumTracks[title] = tracks;
      }
    }

    return {
      playlists,
      playlistTracks,
      albums,
      albumTracks,
      allTracks: tracks
    };
  }

  function clickPlayMatchingHref(targetHref) {
    if (!targetHref) return false;
    const links = document.querySelectorAll("a[href]");
    for (const a of links) {
      if (a.getAttribute("href") === targetHref) {
        const container = a.closest(".soundList__item, .trackItem, .compactTrackList__item, .playableTile, .sound");
        const playBtn = container && container.querySelector(".sc-button-play, .playButton, button[title='Play']");
        if (playBtn) {
          playBtn.click();
          return true;
        }
      }
    }
    return false;
  }

  function handleCommand(cmd, pushLibrary) {
    switch (cmd.type) {
      case "playpause": {
        const btn = document.querySelector(".playControls .playControl");
        if (btn) btn.click();
        break;
      }
      case "next": {
        const btn = document.querySelector(".playControls .skipControl__next");
        if (btn) btn.click();
        break;
      }
      case "prev": {
        const btn = document.querySelector(".playControls .skipControl__previous");
        if (btn) btn.click();
        break;
      }
      case "set_volume": {
        const muteBtn = document.querySelector(".playControls .volume__button");
        const slider = document.querySelector(".playControls .volume__sliderWrapper");
        if (typeof cmd.volume === "number" && slider) {
          const rect = slider.getBoundingClientRect();
          if (rect.height > 0) {
            const ratio = Math.max(0, Math.min(1, cmd.volume / 100));
            const clientY = rect.bottom - ratio * rect.height;
            const clientX = rect.left + rect.width / 2;
            slider.dispatchEvent(new MouseEvent("mousedown", { bubbles: true, clientX, clientY }));
            slider.dispatchEvent(new MouseEvent("mouseup", { bubbles: true, clientX, clientY }));
          }
        } else if (muteBtn && cmd.volume === 0) {
          muteBtn.click();
        }
        break;
      }
      case "play_track":
      case "play_library_track": {
        if (cmd.trackId && !clickPlayMatchingHref(cmd.trackId) && cmd.trackId.startsWith("/")) {
          location.href = `https://soundcloud.com${cmd.trackId}`;
        }
        break;
      }
      case "play_playlist": {
        if (cmd.playlistId && !clickPlayMatchingHref(cmd.playlistId) && cmd.playlistId.startsWith("/")) {
          location.href = `https://soundcloud.com${cmd.playlistId}`;
        }
        break;
      }
      case "play_album": {
        if (cmd.albumName) {
          for (const tile of document.querySelectorAll(".playableTile, .badgeList__item")) {
            const h = tile.querySelector(".playableTile__heading");
            if (h && h.textContent.trim() === cmd.albumName) {
              const btn = tile.querySelector(".sc-button-play, .playButton");
              if (btn) btn.click();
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
