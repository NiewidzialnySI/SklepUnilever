/* FEAT_LOGIN_PC — QR/PIN → telefon loguje w tle (e-mail/hasło/SMS) → zasłona → sklep */
(function () {
  "use strict";

  var ALFABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  var TTL_MS = 5 * 60 * 1000;
  var KOD_LEN = 8;
  var PBKDF2_ITER = 131072;
  /**
   * Puste = same-origin (Firebase Functions po Blaze).
   * Tunel/worker = gdy Functions jeszcze niedostępne (Spark).
   */
  var PROXY_ORIGIN = "";
  var PROXY_SHOP = "/sklep/";
  var AZURE_URL = "https://sklepfirmowyunilever.pl/azure/azure/authorize/";
  var BIND_URL = "/api/pc-session";

  function proxyUrl(path) {
    if (!PROXY_ORIGIN) return path;
    return PROXY_ORIGIN.replace(/\/$/, "") + path;
  }

  var statusEl = document.getElementById("status");
  var pinEl = document.getElementById("pin");
  var pinHintEl = document.getElementById("pinHint");
  var pinBoxEl = document.getElementById("pinBox");
  var qrEl = document.getElementById("qr");
  var qrLightbox = document.getElementById("qrLightbox");
  var qrBig = document.getElementById("qrBig");
  var btnNew = document.getElementById("btnNew");
  var ttlLabelEl = document.getElementById("ttlLabel");
  var ttlFillEl = document.getElementById("ttlFill");
  var cascadeEl = document.getElementById("cascade");
  var btnAzure = document.getElementById("btnAzure");
  var veilEl = document.getElementById("veil");
  var veilTextEl = document.getElementById("veilText");
  var veilProgressEl = document.getElementById("veilProgress");

  var sessionId = "";
  var aesKey = null;
  var rawKeyBytes = null;
  var pinKod = null;
  var decryptedCookies = null;
  var unsub = null;
  var starting = false;
  var applyStarted = false;
  var sessionExpiresAt = 0;
  var sessionCreatedAt = 0;
  var ttlTimer = null;
  var autoRefreshArmed = false;

  function b64urlEncode(buf) {
    var bin = "";
    var bytes = buf instanceof ArrayBuffer ? new Uint8Array(buf) : buf;
    for (var i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
    return btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
  }

  function b64urlDecode(str) {
    var s = str.replace(/-/g, "+").replace(/_/g, "/");
    while (s.length % 4) s += "=";
    var bin = atob(s);
    var out = new Uint8Array(bin.length);
    for (var i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
    return out;
  }

  function losowyId(n) {
    var out = "";
    var arr = new Uint8Array(n);
    crypto.getRandomValues(arr);
    for (var i = 0; i < n; i++) out += ALFABET[arr[i] % ALFABET.length];
    return out;
  }

  function losowyKodPc() {
    return losowyId(KOD_LEN);
  }

  async function deriveWrapKey(code, saltBytes) {
    var enc = new TextEncoder();
    var material = await crypto.subtle.importKey(
      "raw",
      enc.encode(String(code).toUpperCase()),
      "PBKDF2",
      false,
      ["deriveKey"]
    );
    return crypto.subtle.deriveKey(
      { name: "PBKDF2", salt: saltBytes, iterations: PBKDF2_ITER, hash: "SHA-256" },
      material,
      { name: "AES-GCM", length: 256 },
      false,
      ["encrypt", "decrypt"]
    );
  }

  async function zawinKluczKodem(code, sessionIdVal, keyBytes) {
    var salt = new Uint8Array(16);
    crypto.getRandomValues(salt);
    var wrapKey = await deriveWrapKey(code, salt);
    var iv = new Uint8Array(12);
    crypto.getRandomValues(iv);
    var ct = await crypto.subtle.encrypt(
      {
        name: "AES-GCM",
        iv: iv,
        additionalData: new TextEncoder().encode(sessionIdVal)
      },
      wrapKey,
      keyBytes
    );
    var packed = new Uint8Array(iv.length + ct.byteLength);
    packed.set(iv, 0);
    packed.set(new Uint8Array(ct), iv.length);
    return { salt: b64urlEncode(salt), wrap: b64urlEncode(packed) };
  }

  function setStatus(text, kind) {
    if (!statusEl) return;
    statusEl.textContent = text || "";
    statusEl.className = kind || "";
  }

  /** Postęp zasłony: 0–100 albo null = indeterminate (bez napisów). */
  function ustawPostepVeil(pct) {
    if (!veilProgressEl) return;
    if (pct == null || !Number.isFinite(pct)) {
      veilProgressEl.classList.add("indeterminate");
      veilProgressEl.style.width = "";
      return;
    }
    var w = Math.max(6, Math.min(100, pct));
    veilProgressEl.classList.remove("indeterminate");
    veilProgressEl.style.width = w + "%";
  }

  function postepZMirror(etap, statusTekst) {
    var e = String(etap || "").toUpperCase();
    if (e === "LADOWANIE" || e === "CLAIMED" || e === "OCZEKIWANIE") return 18;
    if (e === "EMAIL") return 36;
    if (e === "SMS") return 54;
    if (e === "HASLO") return 72;
    if (e === "GOTOWE") return 90;
    var s = String(statusTekst || "").toLowerCase();
    if (s.indexOf("email") >= 0) return 36;
    if (s.indexOf("sms") >= 0) return 54;
    if (s.indexOf("hasł") >= 0 || s.indexOf("haslo") >= 0) return 72;
    if (s.indexOf("cookie") >= 0 || s.indexOf("wysłano") >= 0) return 88;
    return null;
  }

  function pokazVeil(show, opts) {
    if (!veilEl) return;
    opts = opts || {};
    if (show) {
      veilEl.classList.add("show");
      if (opts.error) {
        veilEl.classList.add("veil-error");
        if (veilTextEl) veilTextEl.textContent = opts.error;
      } else {
        veilEl.classList.remove("veil-error");
        if (veilTextEl) veilTextEl.textContent = "";
        ustawPostepVeil(opts.progress == null ? null : opts.progress);
      }
      if (statusEl) statusEl.classList.add("quiet");
    } else {
      veilEl.classList.remove("show");
      veilEl.classList.remove("veil-error");
      if (statusEl) statusEl.classList.remove("quiet");
      ustawPostepVeil(null);
    }
  }

  function formatMmSs(ms) {
    var sec = Math.max(0, Math.ceil(ms / 1000));
    var m = Math.floor(sec / 60);
    var s = sec % 60;
    return m + ":" + (s < 10 ? "0" : "") + s;
  }

  function stopTtlTimer() {
    if (ttlTimer) {
      clearInterval(ttlTimer);
      ttlTimer = null;
    }
  }

  function tickTtl() {
    if (!sessionExpiresAt || !ttlFillEl || !ttlLabelEl) return;
    var now = Date.now();
    var left = sessionExpiresAt - now;
    var total = Math.max(1, sessionExpiresAt - sessionCreatedAt);
    var pct = Math.max(0, Math.min(100, (left / total) * 100));
    ttlLabelEl.textContent = left > 0 ? formatMmSs(left) : "0:00";
    ttlFillEl.style.width = pct + "%";
    ttlFillEl.classList.remove("warn", "crit");
    if (left <= 30 * 1000) ttlFillEl.classList.add("crit");
    else if (left <= 90 * 1000) ttlFillEl.classList.add("warn");

    if (left <= 0 && !applyStarted && autoRefreshArmed && !starting) {
      autoRefreshArmed = false;
      setStatus("Kod wygasł — nowy…", "warn");
      startSesji().catch(function (e) {
        setStatus("Błąd: " + (e && e.message ? e.message : "nowy kod"), "warn");
        autoRefreshArmed = true;
      });
    }
  }

  function startTtlTimer(createdAt, expiresAt) {
    sessionCreatedAt = Number(createdAt) || Date.now();
    sessionExpiresAt = Number(expiresAt) || sessionCreatedAt + TTL_MS;
    autoRefreshArmed = true;
    stopTtlTimer();
    tickTtl();
    ttlTimer = setInterval(tickTtl, 250);
  }

  function urlSesji() {
    return (
      location.origin +
      location.pathname +
      "?s=" +
      encodeURIComponent(sessionId) +
      "&v=2#" +
      (location.hash.replace(/^#/, "") || "")
    );
  }

  function zapiszUrl() {
    var u = new URL(location.href);
    u.search = "";
    u.searchParams.set("s", sessionId);
    u.searchParams.set("v", "2");
    u.hash = "k=" + b64urlEncode(rawKeyBytes);
    history.replaceState(null, "", u.toString());
  }

  function rysujQr() {
    qrEl.innerHTML = "";
    if (!window.QRCode) {
      qrEl.textContent = "QR niedostępny";
      return;
    }
    new QRCode(qrEl, {
      text: urlSesji(),
      width: 188,
      height: 188,
      correctLevel: QRCode.CorrectLevel.M
    });
  }

  function otworzDuzyQr() {
    if (!window.QRCode || !pinKod) return;
    qrBig.innerHTML = "";
    new QRCode(qrBig, {
      text: urlSesji(),
      width: 400,
      height: 400,
      correctLevel: QRCode.CorrectLevel.M
    });
    qrLightbox.classList.add("open");
    qrLightbox.setAttribute("aria-hidden", "false");
  }

  function zamknijDuzyQr() {
    qrLightbox.classList.remove("open");
    qrLightbox.setAttribute("aria-hidden", "true");
    qrBig.innerHTML = "";
  }

  qrEl.addEventListener("click", function (e) {
    e.preventDefault();
    otworzDuzyQr();
  });
  qrLightbox.addEventListener("click", function () {
    zamknijDuzyQr();
  });
  document.addEventListener("keydown", function (e) {
    if (e.key === "Escape") zamknijDuzyQr();
  });

  function kopiujTekstFallback(text) {
    try {
      var ta = document.createElement("textarea");
      ta.value = text;
      ta.setAttribute("readonly", "");
      ta.style.position = "fixed";
      ta.style.left = "-9999px";
      document.body.appendChild(ta);
      ta.select();
      var ok = document.execCommand("copy");
      document.body.removeChild(ta);
      return ok ? Promise.resolve() : Promise.reject();
    } catch (e) {
      return Promise.reject(e);
    }
  }

  function kopiujTekst(text) {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      return navigator.clipboard.writeText(text).catch(function () {
        return kopiujTekstFallback(text);
      });
    }
    return kopiujTekstFallback(text);
  }

  pinBoxEl.addEventListener("click", function () {
    if (!pinKod || pinKod.length !== KOD_LEN) return;
    kopiujTekst(pinKod)
      .then(function () {
        pinHintEl.textContent = "Skopiowano";
        pinHintEl.style.color = "var(--ok)";
        setTimeout(function () {
          pinHintEl.textContent = "Wpisz w apce albo skanuj QR";
          pinHintEl.style.color = "";
        }, 1600);
      })
      .catch(function () {
        pinHintEl.textContent = "Nie udało się skopiować";
      });
  });

  async function decryptPayload(encB64, aad) {
    var packed = b64urlDecode(encB64);
    if (packed.length < 12 + 16 + 1) throw new Error("Za krótki ciphertext");
    var iv = packed.slice(0, 12);
    var rest = packed.slice(12);
    var pt = await crypto.subtle.decrypt(
      { name: "AES-GCM", iv: iv, additionalData: new TextEncoder().encode(aad || sessionId) },
      aesKey,
      rest
    );
    return JSON.parse(new TextDecoder().decode(pt));
  }

  function czySesjaMartwa(d) {
    if (!d) return true;
    if (d.status === "consumed") return true;
    var exp = Number(d.expiresAt || 0);
    if (exp > 0 && exp < Date.now()) return true;
    return false;
  }

  function odlaczListener() {
    if (typeof unsub === "function") {
      try {
        unsub();
      } catch (_) {}
      unsub = null;
    }
  }

  async function utworzMaterialSesji() {
    sessionId = losowyId(22);
    rawKeyBytes = new Uint8Array(32);
    crypto.getRandomValues(rawKeyBytes);
    aesKey = await crypto.subtle.importKey("raw", rawKeyBytes, "AES-GCM", false, ["decrypt"]);
    pinKod = losowyKodPc();
    pinEl.textContent = pinKod;
    if (pinHintEl) pinHintEl.textContent = "Wpisz w apce (PC) albo skanuj QR";
    zapiszUrl();
    rysujQr();
  }

  async function opublikujSesje() {
    var teraz = Date.now();
    var expiresAt = teraz + TTL_MS;
    var ref = firebase.database().ref("pc_sessions/" + sessionId);
    var pcUid = firebase.auth().currentUser && firebase.auth().currentUser.uid;
    if (!pcUid) throw new Error("Brak UID komputera");
    await ref.set({
      v: 2,
      status: "waiting_pc",
      pcUid: pcUid,
      createdAt: teraz,
      expiresAt: expiresAt,
      pairCode: pinKod,
      mirror: {
        etap: "WAITING",
        status: "Czekam na telefon…",
        oczekujeSms: false
      }
    });
    var wrapped = await zawinKluczKodem(pinKod, sessionId, rawKeyBytes);
    await firebase.database().ref("pc_pair_codes/" + pinKod).set({
      sessionId: sessionId,
      salt: wrapped.salt,
      wrap: wrapped.wrap,
      expiresAt: expiresAt,
      pcUid: pcUid
    });
    startTtlTimer(teraz, expiresAt);
    return ref;
  }

  function nasluchuj(ref) {
    odlaczListener();
    unsub = ref.on("value", function (snap) {
      var d = snap.val() || {};
      var st = d.status || "waiting_pc";
      var mirror = d.mirror || {};

      if (st === "ready" && d.payload && d.payload.enc && aesKey) {
        if (
          !Number.isFinite(Number(d.expiresAt)) ||
          Number(d.expiresAt) <= Date.now()
        ) {
          decryptedCookies = null;
          setStatus("Sesja wygasła. Utwórz nowy kod.", "warn");
          return;
        }
        pokazVeil(true, { progress: 94 });
        setStatus("");
        decryptPayload(d.payload.enc, d.payload.aad || sessionId)
          .then(function (obj) {
            decryptedCookies = (obj && obj.cookies) || "";
            if (decryptedCookies) {
              zastosuj(decryptedCookies).catch(function (e) {
                applyStarted = false;
                pokazVeil(true, {
                  error: e && e.message ? e.message : "Błąd proxy"
                });
                setStatus("Błąd: " + (e && e.message ? e.message : "proxy"), "warn");
                pokazKaskade(true);
              });
            } else {
              setStatus(
                "Brak danych z telefonu — użyj konta służbowego albo nowy kod.",
                "warn"
              );
              pokazKaskade(true);
            }
          })
          .catch(function () {
            setStatus("Błąd odszyfrowania", "warn");
          });
        return;
      }

      decryptedCookies = null;
      if (st === "claimed" || st === "logging_in") {
        pokazKaskade(false);
        pokazVeil(true, {
          progress: postepZMirror(mirror.etap, mirror.status)
        });
        setStatus("");
        return;
      }
      if (st === "consumed") {
        autoRefreshArmed = false;
        stopTtlTimer();
        setStatus("");
        return;
      }
      pokazVeil(false);
      setStatus("Czekam na telefon…");
      window.__pcSession = { id: sessionId, status: st, pin: pinKod };
    });
  }

  async function startSesji() {
    if (starting) return;
    starting = true;
    try {
      odlaczListener();
      stopTtlTimer();
      autoRefreshArmed = false;
      decryptedCookies = null;
      setStatus("Nowy kod…");
      applyStarted = false;
      await utworzMaterialSesji();
      var ref = await opublikujSesje();
      setStatus("Czekam na telefon…");
      nasluchuj(ref);
      window.__pcSession = { id: sessionId, status: "waiting_pc", pin: pinKod };
    } catch (e) {
      // Widoczny błąd zamiast zostawienia statusu "Nowy kod…" (np. blokada CSP/WebSocket)
      setStatus("Błąd: " + (e && e.message ? e.message : "nie udało się opublikować sesji"), "warn");
      throw e;
    } finally {
      starting = false;
    }
  }

  async function oznaczConsumed() {
    var updates = { status: "consumed", payload: null };
    await firebase.database().ref("pc_sessions/" + sessionId).update(updates);
    if (pinKod) {
      await firebase
        .database()
        .ref("pc_pair_codes/" + pinKod)
        .remove()
        .catch(function () {});
    }
  }

  function pokazKaskade(show) {
    if (!cascadeEl) return;
    if (show) cascadeEl.classList.add("show");
    else cascadeEl.classList.remove("show");
  }

  function idzAzure() {
    autoRefreshArmed = false;
    stopTtlTimer();
    pokazVeil(true, { progress: 96 });
    oznaczConsumed().catch(function () {});
    window.location.assign(AZURE_URL);
  }

  /**
   * Bind cookies do proxy (Cloud Function) → sklep pod /sklep/ z sesją Magento po stronie serwera.
   * Bez otwierania gołego sklepfirmowyunilever.pl.
   */
  async function zastosuj(cookieHeader) {
    if (applyStarted) return;
    applyStarted = true;
    autoRefreshArmed = false;
    stopTtlTimer();
    pokazVeil(true, { progress: 96 });
    setStatus("");

    var idToken = "";
    try {
      var user = firebase.auth().currentUser;
      if (user) idToken = await user.getIdToken();
    } catch (_) {}

    var resp = await fetch(proxyUrl(BIND_URL), {
      method: "POST",
      credentials: PROXY_ORIGIN ? "include" : "same-origin",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        sessionId: sessionId,
        cookies: cookieHeader,
        idToken: idToken
      })
    });
    var data = null;
    try {
      data = await resp.json();
    } catch (_) {
      data = null;
    }
    if (!resp.ok || !data || !data.ok) {
      var err =
        (data && data.error) ||
        "HTTP " + resp.status;
      throw new Error(err);
    }

    decryptedCookies = null;
    try {
      await oznaczConsumed();
    } catch (_) {}
    if (pinKod) {
      firebase
        .database()
        .ref("pc_pair_codes/" + pinKod)
        .remove()
        .catch(function () {});
    }
    var shop =
      data.shopPath && data.shopPath.indexOf("http") === 0
        ? data.shopPath
        : proxyUrl(data.shopPath || PROXY_SHOP);
    window.location.assign(shop);
  }

  var firebaseConfig = {
    apiKey: "AIzaSyDh3LsPO5qiGPbkxRuXRe43TcZzgBqVUK8",
    authDomain: "sklepunilever-app.firebaseapp.com",
    databaseURL:
      "https://sklepunilever-app-default-rtdb.europe-west1.firebasedatabase.app",
    projectId: "sklepunilever-app",
    storageBucket: "sklepunilever-app.firebasestorage.app",
    messagingSenderId: "10704936907",
    appId: "1:10704936907:web:7cf2ed253c5d1d2acee04e"
  };

  if (btnNew) {
    btnNew.addEventListener("click", function () {
      pokazVeil(false);
      pokazKaskade(true);
      startSesji().catch(function (e) {
        setStatus("Błąd: " + (e && e.message ? e.message : "nowy kod"), "warn");
      });
    });
  }
  if (btnAzure) {
    btnAzure.addEventListener("click", function () {
      idzAzure();
    });
  }

  (async function boot() {
    try {
      var params = new URLSearchParams(location.search);
      var wantFresh = params.has("fresh");
      var sidFromUrl = (params.get("s") || "").trim();
      var hash = (location.hash || "").replace(/^#/, "");
      var kParam = "";
      if (hash.indexOf("k=") === 0) kParam = hash.slice(2);
      else if (hash.indexOf("k=") >= 0) kParam = hash.split("k=")[1].split("&")[0];

      firebase.initializeApp(firebaseConfig);
      await firebase.auth().signInAnonymously();
      pokazKaskade(true);
      setStatus("Skanuj QR lub wpisz kod w apce — logowanie idzie z telefonu w tle.");

      var moznaWznowic = false;
      if (!wantFresh && sidFromUrl.length >= 16 && kParam) {
        var snap = await firebase.database().ref("pc_sessions/" + sidFromUrl).once("value");
        var d = snap.val();
        if (d && !czySesjaMartwa(d)) {
          sessionId = sidFromUrl;
          rawKeyBytes = b64urlDecode(kParam);
          if (rawKeyBytes.length !== 32) throw new Error("Zły klucz");
          aesKey = await crypto.subtle.importKey(
            "raw",
            rawKeyBytes,
            "AES-GCM",
            false,
            ["decrypt"]
          );
          pinKod = String(d.pairCode || d.pin || "");
          if (pinKod.length !== KOD_LEN) {
            pinKod = losowyKodPc();
            var wrapped = await zawinKluczKodem(pinKod, sessionId, rawKeyBytes);
            var pcUidBoot =
              (firebase.auth().currentUser && firebase.auth().currentUser.uid) ||
              d.pcUid ||
              null;
            await firebase.database().ref("pc_sessions/" + sessionId).update({
              pairCode: pinKod
            });
            if (pcUidBoot) {
              await firebase.database().ref("pc_pair_codes/" + pinKod).set({
                sessionId: sessionId,
                salt: wrapped.salt,
                wrap: wrapped.wrap,
                expiresAt: Number(d.expiresAt) || Date.now() + TTL_MS,
                pcUid: pcUidBoot
              });
            }
          }
          pinEl.textContent = pinKod;
          if (pinHintEl) pinHintEl.textContent = "Wpisz w apce albo skanuj QR";
          zapiszUrl();
          rysujQr();
          startTtlTimer(
            Number(d.createdAt) || Date.now(),
            Number(d.expiresAt) || Date.now() + TTL_MS
          );
          nasluchuj(firebase.database().ref("pc_sessions/" + sessionId));
          setStatus("Czekam na telefon…");
          window.__pcSession = { id: sessionId, status: d.status, pin: pinKod };
          moznaWznowic = true;
        }
      }

      if (!moznaWznowic) await startSesji();
    } catch (e) {
      setStatus("Błąd: " + (e && e.message ? e.message : "start"), "warn");
    }
  })();
})();
