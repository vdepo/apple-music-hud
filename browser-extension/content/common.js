(() => {
  const HEARTBEAT_MS = 4000;

  function sendSync(payload) {
    return new Promise((resolve) => {
      try {
        chrome.runtime.sendMessage({ type: "BRIDGE_SYNC", payload }, (resp) => {
          void chrome.runtime.lastError;
          resolve(resp || { ok: false });
        });
      } catch (_) {
        resolve({ ok: false });
      }
    });
  }

  function sendDisconnect(provider) {
    try {
      chrome.runtime.sendMessage({ type: "BRIDGE_DISCONNECT", provider }, () => {
        void chrome.runtime.lastError;
      });
    } catch (_) {
      // Extension context may be unloading.
    }
  }

  function parseDurationText(raw) {
    if (!raw || typeof raw !== "string") return 0;
    const cleaned = raw.trim().replace(/[^0-9:]/g, "");
    if (!cleaned) return 0;
    const parts = cleaned.split(":").map((p) => parseInt(p, 10));
    if (parts.some((n) => Number.isNaN(n))) return 0;
    if (parts.length === 2) return parts[0] * 60 + parts[1];
    if (parts.length === 3) return parts[0] * 3600 + parts[1] * 60 + parts[2];
    return 0;
  }

  function extractCssUrl(el) {
    if (!el) return "";
    const bg = el.style && el.style.backgroundImage ? el.style.backgroundImage : getComputedStyle(el).backgroundImage;
    if (!bg || bg === "none") return "";
    const match = bg.match(/url\(["']?(https?:\/\/[^"')]+)["']?\)/i);
    return match ? match[1] : "";
  }

  function dedupBy(items, keyFn) {
    const seen = new Set();
    const out = [];
    for (const item of items) {
      const k = keyFn(item);
      if (!k || seen.has(k)) continue;
      seen.add(k);
      out.push(item);
    }
    return out;
  }

  function startBridgeClient({ provider, readState, readLibrary, handleCommand }) {
    let lastSig = "";
    let lastSentAt = 0;

    function push(includeLibrary) {
      const state = readState();
      const payload = { provider, state };
      if (includeLibrary) {
        const lib = readLibrary();
        if (lib.playlists && lib.playlists.length) payload.playlists = lib.playlists;
        if (lib.playlistTracks && Object.keys(lib.playlistTracks).length) payload.playlistTracks = lib.playlistTracks;
        if (lib.albums && lib.albums.length) payload.albums = lib.albums;
        if (lib.albumTracks && Object.keys(lib.albumTracks).length) payload.albumTracks = lib.albumTracks;
        if (lib.allTracks && lib.allTracks.length) payload.allTracks = lib.allTracks;
      }
      lastSentAt = Date.now();
      sendSync(payload);
    }

    function tick() {
      const state = readState();
      const sig = JSON.stringify([
        state.hasTrack,
        state.playing,
        state.trackId,
        state.title,
        state.artist,
        Math.round(state.durationSeconds || 0),
        state.volume,
        state.artworkUrl
      ]);
      const now = Date.now();
      if (sig !== lastSig || now - lastSentAt >= HEARTBEAT_MS) {
        lastSig = sig;
        push(false);
      }
    }

    chrome.runtime.onMessage.addListener((msg) => {
      if (!msg || msg.type !== "BRIDGE_COMMAND" || !msg.command) return;
      Promise.resolve(handleCommand(msg.command, () => push(true))).catch(() => {});
    });

    window.addEventListener("pagehide", () => sendDisconnect(provider));

    // Initial sync after SPA settles, plus periodic lightweight heartbeat
    setTimeout(() => push(true), 1200);
    setInterval(tick, 1000);
    setInterval(() => push(true), 20000);

    return { push };
  }

  window.AppleMusicHudBridge = {
    sendSync,
    sendDisconnect,
    parseDurationText,
    extractCssUrl,
    dedupBy,
    startBridgeClient
  };
})();
