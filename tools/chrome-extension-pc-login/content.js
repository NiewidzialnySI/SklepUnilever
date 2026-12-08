(function () {
  "use strict";

  const TRUSTED_ORIGINS = [
    "https://sklepunilever-app.web.app",
    "https://sklepunilever-app.firebaseapp.com"
  ];

  if (!TRUSTED_ORIGINS.includes(location.origin)) {
    return;
  }

  function reply(type, payload) {
    window.postMessage(
      Object.assign({ source: "sklep-unilever-pc-login-ext", type: type }, payload || {}),
      location.origin
    );
  }

  window.addEventListener("message", (event) => {
    if (event.source !== window) return;
    if (event.origin !== location.origin) return;
    const data = event.data;
    if (!data || data.source !== "sklep-unilever-pc-login") return;

    if (data.type === "PING") {
      window.postMessage(
        { source: "sklep-unilever-pc-login-ext", type: "PONG" },
        location.origin
      );
      return;
    }

    if (data.type === "APPLY_COOKIES") {
      chrome.runtime.sendMessage(
        {
          type: "APPLY_COOKIES",
          sessionId: data.sessionId,
          cookies: data.cookies,
          keepControlPage: data.keepControlPage !== false,
          openShop: data.openShop !== false,
          autoPrivacy: !!data.autoPrivacy
        },
        (res) => {
          reply("APPLY_RESULT", {
            ok: !!(res && res.ok),
            error: res && res.error,
            shopTabId: res && res.shopTabId
          });
        }
      );
      return;
    }

    if (data.type === "OPEN_SHOP" || data.type === "AUTO_PRIVACY") {
      chrome.runtime.sendMessage(
        { type: data.type, sessionId: data.sessionId, focus: !!data.focus },
        (res) => {
          reply("SHOP_ACTION_RESULT", {
            ok: !!(res && res.ok),
            message: (res && res.message) || (res && res.error) || ""
          });
        }
      );
    }
  });
})();
