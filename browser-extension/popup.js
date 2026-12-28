const portInput = document.getElementById("port");
const tokenInput = document.getElementById("token");
const statusEl = document.getElementById("status");
const saveBtn = document.getElementById("save");
const testBtn = document.getElementById("test");

function setStatus(text, kind) {
  statusEl.textContent = text;
  statusEl.className = kind || "";
}

async function load() {
  const cfg = await chrome.storage.local.get({ port: 28474, token: "" });
  portInput.value = cfg.port || 28474;
  tokenInput.value = cfg.token || "";
  if (cfg.token) {
    checkHealth();
  } else {
    setStatus("Paste token from config/applemusichud-bridge.json", "");
  }
}

async function save() {
  const port = Math.max(1, Math.min(65535, Number(portInput.value) || 28474));
  const token = tokenInput.value.trim();
  await chrome.storage.local.set({ port, token });
  await chrome.runtime.sendMessage({ type: "BRIDGE_CONFIG_UPDATED" });
  setStatus("Saved. Checking connection...", "");
  await checkHealth();
}

async function checkHealth() {
  setStatus("Checking 127.0.0.1...", "");
  try {
    const res = await chrome.runtime.sendMessage({ type: "BRIDGE_HEALTH" });
    if (res && res.ok && res.data) {
      const c = res.data.connected || {};
      const active = [
        c.youtube_music ? "YT Music" : null,
        c.soundcloud ? "SoundCloud" : null
      ].filter(Boolean);
      setStatus(
        active.length
          ? `Connected (port ${res.data.port}) • Active: ${active.join(", ")}`
          : `Connected (port ${res.data.port}) • Open YT Music or SoundCloud`,
        "ok"
      );
    } else if (res && res.status === 401) {
      setStatus("Unauthorized (401): check token", "err");
    } else {
      setStatus("Bridge offline: launch Minecraft with mod", "err");
    }
  } catch (e) {
    setStatus(`Error: ${e.message || e}`, "err");
  }
}

saveBtn.addEventListener("click", save);
testBtn.addEventListener("click", checkHealth);
load();
