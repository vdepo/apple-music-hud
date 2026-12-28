const DEFAULT_PORT = 28474;
const LONG_POLL_MS = 15000;

const activeTabs = new Map(); // provider -> tabId
const pollingLoops = new Map(); // provider -> AbortController

async function getConfig() {
  const data = await chrome.storage.local.get({ port: DEFAULT_PORT, token: "" });
  const port = Number(data.port) > 0 && Number(data.port) <= 65535 ? Number(data.port) : DEFAULT_PORT;
  return { port, token: String(data.token || "").trim() };
}

async function bridgeFetch(path, options = {}) {
  const { port, token } = await getConfig();
  if (!token) {
    throw new Error("missing_token");
  }
  const headers = Object.assign(
    { "X-Bridge-Token": token },
    options.body ? { "Content-Type": "application/json" } : {},
    options.headers || {}
  );
  return fetch(`http://127.0.0.1:${port}${path}`, {
    method: options.method || "GET",
    headers,
    body: options.body,
    signal: options.signal
  });
}

function stopPollLoop(provider) {
  const ctrl = pollingLoops.get(provider);
  if (ctrl) {
    ctrl.abort();
    pollingLoops.delete(provider);
  }
}

async function startPollLoop(provider) {
  if (pollingLoops.has(provider)) {
    return;
  }
  const ctrl = new AbortController();
  pollingLoops.set(provider, ctrl);

  while (!ctrl.signal.aborted && activeTabs.has(provider)) {
    try {
      const resp = await bridgeFetch(
        `/v1/commands?provider=${encodeURIComponent(provider)}&waitMs=${LONG_POLL_MS}`,
        { signal: ctrl.signal }
      );
      if (resp.status === 200) {
        const data = await resp.json();
        const commands = Array.isArray(data.commands) ? data.commands : [];
        const tabId = activeTabs.get(provider);
        if (tabId != null && commands.length > 0) {
          for (const cmd of commands) {
            chrome.tabs.sendMessage(tabId, { type: "BRIDGE_COMMAND", command: cmd }).catch(() => {});
          }
        }
      } else {
        await delay(3000, ctrl.signal);
      }
    } catch (err) {
      if (ctrl.signal.aborted) break;
      await delay(3000, ctrl.signal);
    }
  }

  if (pollingLoops.get(provider) === ctrl) {
    pollingLoops.delete(provider);
  }
}

function delay(ms, signal) {
  return new Promise((resolve) => {
    const id = setTimeout(resolve, ms);
    if (signal) {
      signal.addEventListener("abort", () => {
        clearTimeout(id);
        resolve();
      }, { once: true });
    }
  });
}

async function notifyDisconnect(provider) {
  try {
    await bridgeFetch("/v1/disconnect", {
      method: "POST",
      body: JSON.stringify({ provider })
    });
  } catch (_) {
    // Mod may be closed; ignore.
  }
}

chrome.runtime.onMessage.addListener((msg, sender, sendResponse) => {
  if (!msg || typeof msg !== "object") return false;

  if (msg.type === "BRIDGE_SYNC" && msg.payload && msg.payload.provider) {
    const provider = msg.payload.provider;
    if (sender.tab && sender.tab.id != null) {
      activeTabs.set(provider, sender.tab.id);
      startPollLoop(provider);
    }
    bridgeFetch("/v1/sync", {
      method: "POST",
      body: JSON.stringify(msg.payload)
    })
      .then((r) => sendResponse({ ok: r.ok, status: r.status }))
      .catch((e) => sendResponse({ ok: false, error: String(e && e.message || e) }));
    return true;
  }

  if (msg.type === "BRIDGE_DISCONNECT" && msg.provider) {
    const provider = msg.provider;
    if (!sender.tab || activeTabs.get(provider) === sender.tab.id) {
      activeTabs.delete(provider);
      stopPollLoop(provider);
      notifyDisconnect(provider);
    }
    sendResponse({ ok: true });
    return false;
  }

  if (msg.type === "BRIDGE_HEALTH") {
    bridgeFetch("/health")
      .then(async (r) => {
        const body = r.ok ? await r.json() : null;
        sendResponse({ ok: r.ok, status: r.status, data: body });
      })
      .catch((e) => sendResponse({ ok: false, error: String(e && e.message || e) }));
    return true;
  }

  if (msg.type === "BRIDGE_CONFIG_UPDATED") {
    for (const provider of Array.from(activeTabs.keys())) {
      stopPollLoop(provider);
      startPollLoop(provider);
    }
    sendResponse({ ok: true });
    return false;
  }

  return false;
});

chrome.tabs.onRemoved.addListener((tabId) => {
  for (const [provider, activeId] of activeTabs.entries()) {
    if (activeId === tabId) {
      activeTabs.delete(provider);
      stopPollLoop(provider);
      notifyDisconnect(provider);
    }
  }
});
