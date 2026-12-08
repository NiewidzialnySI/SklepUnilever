const SHOP_URL = "https://sklepfirmowyunilever.pl/";
const SHOP_HOST = "sklepfirmowyunilever.pl";
const CONTROL_ORIGINS = [
  "https://sklepunilever-app.web.app",
  "https://sklepunilever-app.firebaseapp.com"
];

let lastShopTabId = null;

function parseCookieHeader(header) {
  if (!header || typeof header !== "string") return [];
  return header
    .split(";")
    .map((p) => p.trim())
    .filter(Boolean)
    .map((pair) => {
      const i = pair.indexOf("=");
      if (i < 0) return null;
      return {
        name: pair.slice(0, i).trim(),
        value: pair.slice(i + 1).trim()
      };
    })
    .filter(Boolean);
}

async function applyCookies(cookieHeader) {
  const parts = parseCookieHeader(cookieHeader);
  for (const c of parts) {
    try {
      await chrome.cookies.set({
        url: SHOP_URL,
        name: c.name,
        value: c.value,
        domain: SHOP_HOST,
        path: "/",
        secure: true
      });
    } catch (e) {
      console.warn("cookie set fail", c.name, e);
    }
  }
}

async function openShopInTab(tabId, { autoPrivacy }) {
  lastShopTabId = tabId;
  await chrome.tabs.update(tabId, { url: SHOP_URL, active: true });
  if (autoPrivacy) {
    const listener = (id, info) => {
      if (id !== tabId || info.status !== "complete") return;
      chrome.tabs.onUpdated.removeListener(listener);
      chrome.tabs.sendMessage(tabId, { type: "RUN_PRIVACY" }).catch(() => {});
    };
    chrome.tabs.onUpdated.addListener(listener);
    setTimeout(() => {
      chrome.tabs.sendMessage(tabId, { type: "RUN_PRIVACY" }).catch(() => {});
    }, 2500);
  }
  return tabId;
}

async function focusOrOpenShop(senderTabId) {
  const id = senderTabId || lastShopTabId;
  if (id != null) {
    try {
      await chrome.tabs.get(id);
      return openShopInTab(id, { autoPrivacy: false });
    } catch (_) {}
  }
  const tab = await chrome.tabs.create({ url: SHOP_URL, active: true });
  lastShopTabId = tab.id;
  return tab.id;
}

async function runPrivacyOnShop() {
  const tabId = lastShopTabId;
  if (tabId == null) {
    return { ok: false, message: "Brak karty sklepu" };
  }
  try {
    const res = await chrome.tabs.sendMessage(tabId, { type: "RUN_PRIVACY" });
    return res || { ok: false, message: "Brak odpowiedzi ze sklepu" };
  } catch (e) {
    return { ok: false, error: String(e) };
  }
}

/** PC-05: ufaj tylko CONTROL_ORIGINS (sender.url + tab + top frame). */
function trustedSender(sender) {
  if (!sender || !sender.url || !sender.tab) return false;
  try {
    const url = new URL(sender.url);
    const tabUrl = new URL(sender.tab.url || sender.url);
    return (
      url.protocol === "https:" &&
      CONTROL_ORIGINS.includes(url.origin) &&
      tabUrl.origin === url.origin &&
      sender.frameId === 0
    );
  } catch (_) {
    return false;
  }
}

chrome.runtime.onMessage.addListener((msg, sender, sendResponse) => {
  if (!msg || typeof msg !== "object" || !msg.type) return false;

  if (!trustedSender(sender)) {
    sendResponse({ ok: false, error: "UNTRUSTED_SENDER" });
    return false;
  }

  if (msg.type === "APPLY_COOKIES" && msg.cookies) {
    (async () => {
      await applyCookies(msg.cookies);
      const tabId = sender.tab && sender.tab.id;
      if (msg.openShop !== false && tabId != null) {
        await openShopInTab(tabId, { autoPrivacy: !!msg.autoPrivacy });
      }
      return { ok: true, shopTabId: tabId, sameTab: true };
    })()
      .then((r) => sendResponse(r))
      .catch((e) => sendResponse({ ok: false, error: String(e) }));
    return true;
  }

  if (msg.type === "OPEN_SHOP") {
    focusOrOpenShop(sender.tab && sender.tab.id)
      .then((id) => sendResponse({ ok: true, shopTabId: id, message: "Sklep" }))
      .catch((e) => sendResponse({ ok: false, error: String(e) }));
    return true;
  }

  if (msg.type === "AUTO_PRIVACY") {
    runPrivacyOnShop()
      .then((r) => sendResponse(r))
      .catch((e) => sendResponse({ ok: false, error: String(e) }));
    return true;
  }

  return false;
});
