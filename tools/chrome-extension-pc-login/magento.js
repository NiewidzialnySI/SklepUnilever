/* Auto-akcje na sklepfirmowyunilever.pl — sterowane z wieży kontroli */
(function () {
  "use strict";

  function widoczny(el) {
    if (!el) return false;
    const st = window.getComputedStyle(el);
    if (st.display === "none" || st.visibility === "hidden" || st.opacity === "0") return false;
    const r = el.getBoundingClientRect();
    return r.width > 2 && r.height > 2;
  }

  function klik(el) {
    if (!el) return false;
    try {
      el.click();
      return true;
    } catch (_) {
      return false;
    }
  }

  function akceptujCookies() {
    const amasty =
      document.querySelector(".amgdprcookie-modal-container._show, .modal-popup.amgdprcookie-modal-container._show, aside.amgdprcookie-modal-container._show") ||
      document.querySelector(".amgdprcookie-modal-container, [data-role=gdpr-cookie-container]");
    const allow =
      (amasty &&
        (amasty.querySelector("button.amgdprcookie-button.-allow") ||
          amasty.querySelector(".amgdprcookie-button.-allow") ||
          amasty.querySelector("button.amgdprcookie-button.-save"))) ||
      document.querySelector("button.amgdprcookie-button.-allow") ||
      document.querySelector(".amgdprcookie-buttons-block .amgdprcookie-button.-allow") ||
      document.querySelector('[data-amcookie-js="allow"]');
    if (allow && widoczny(allow) && klik(allow)) return "Amasty: Allow";

    const meet =
      document.getElementById("m-cookienotice") ||
      document.querySelector(".m-cookienotice") ||
      document.getElementById("action-custom-css");
    if (meet) {
      const btn =
        meet.querySelector("button, .btn, a.accept, [data-accept]") ||
        document.querySelector("#m-cookienotice button, #cookieNoticeAccept, .cookieNoticeAccept");
      if (btn && klik(btn)) return "Meetanshi: accept";
      if (typeof window.cookieNoticeAccept === "function") {
        try {
          window.cookieNoticeAccept();
          return "cookieNoticeAccept()";
        } catch (_) {}
      }
    }

    // NIE klikamy linków „polityka…” (to nawiguje zamiast akceptować).
    const generic = Array.from(
      document.querySelectorAll("button, [role=button], a.btn, a.button")
    ).find((el) => {
      const t = (el.textContent || "").trim().toLowerCase();
      if (!widoczny(el) || !t) return false;
      if (t.includes("polityk") && !t.includes("akcept")) return false;
      return (
        t.includes("akceptuj") ||
        t.includes("accept all") ||
        t.includes("accept") ||
        t.includes("zgadzam") ||
        t.includes("rozumiem") ||
        t.includes("allow all") ||
        t === "allow" ||
        t === "ok"
      );
    });
    if (generic && klik(generic)) return "Generic: " + (generic.textContent || "").trim().slice(0, 40);
    return null;
  }

  chrome.runtime.onMessage.addListener((msg, _sender, sendResponse) => {
    if (!msg || msg.type !== "RUN_PRIVACY") return;
    const result = akceptujCookies();
    sendResponse({
      ok: !!result,
      message: result ? "Kliknięto: " + result : "Nie znaleziono banera cookies / polityki"
    });
    return true;
  });

  // Auto przy pierwszym loadzie (gdy Apply włączy autoPrivacy)
  if (sessionStorage.getItem("sklepPcAutoPrivacy") === "1") {
    sessionStorage.removeItem("sklepPcAutoPrivacy");
    setTimeout(() => {
      akceptujCookies();
    }, 1200);
  }
})();
