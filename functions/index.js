"use strict";

const crypto = require("crypto");
// cookie v2: parse->parseCookie (ta sama sygnatura), a serialize zastąpiono
// stringifyCookie o INNEJ sygnaturze (obiekt {name:value, ...opts}) — nie nadaje
// się jako zamiennik 1:1. Dlatego adapter: parse z v2 + własny serialize
// o starej sygnaturze (name, value, options) -> nagłówek Set-Cookie.
const cookieNative = require("cookie");
function serializeCookieOld(name, value, options) {
  const opts = options || {};
  let str = `${name}=${encodeURIComponent(String(value))}`;
  if (opts.path) str += `; Path=${opts.path}`;
  if (typeof opts.maxAge === "number") str += `; Max-Age=${Math.floor(opts.maxAge)}`;
  if (opts.httpOnly) str += "; HttpOnly";
  if (opts.secure) str += "; Secure";
  if (opts.sameSite) {
    const ss = String(opts.sameSite);
    str += `; SameSite=${ss.charAt(0).toUpperCase()}${ss.slice(1).toLowerCase()}`;
  }
  return str;
}
const cookie = {
  parse: cookieNative.parseCookie,
  serialize: serializeCookieOld
};
const admin = require("firebase-admin");
const { getAuth } = require("firebase-admin/auth");
const { onRequest } = require("firebase-functions/v2/https");
const { setGlobalOptions } = require("firebase-functions/v2");
const { defineSecret } = require("firebase-functions/params");
const { parseCookieHeader, toCookieHeader, applySetCookie } = require("./jar");
const {
  PROXY_PREFIX,
  magentoOrigin,
  rewriteLocation,
  rewriteMagentoUrlsInText,
  rewriteBodyText,
  rewriteOutgoingRequestUrl,
  rewriteOutgoingBody,
  toMagentoSideUrl,
  shouldRewrite
} = require("./rewrite");

setGlobalOptions({ region: "europe-west1", maxInstances: 20 });

admin.initializeApp();
// firebase-admin v14: modularne API (admin.database() usunięte)
const { getDatabase, ServerValue } = require("firebase-admin/database");
const db = getDatabase();

// Firebase Hosting przekazuje do Functions TYLKO cookie `__session`.
const PROXY_COOKIE = "__session";
// Audyt: sekret WYŁĄCZNIE jako Firebase Secret (defineSecret + secrets: w onRequest).
// Bez deklaracji defineSecret sekret NIE jest wstrzykiwany do runtime (logi pcApi:
// "PC_PROXY_HMAC_SECRET nieustawiony" -> 500 "server" na stronie PC).
// Ustaw: firebase functions:secrets:set PC_PROXY_HMAC_SECRET
const pcProxyHmacSecret = defineSecret("PC_PROXY_HMAC_SECRET");
function hmacSecret() {
  // Leniwy odczyt: NIE wołaj przy ładowaniu modułu (deploy-time analysis rzuca:
  // "Cannot access the value of secret ... during function deployment").
  try {
    return pcProxyHmacSecret.value() || process.env.PC_PROXY_HMAC_SECRET || "";
  } catch (_) {
    return process.env.PC_PROXY_HMAC_SECRET || "";
  }
}
if (!hmacReady()) {
  console.error(
    "PC_PROXY_HMAC_SECRET nieustawiony lub za krótki (min. 32 znaki) — ustaw sekret: firebase functions:secrets:set PC_PROXY_HMAC_SECRET"
  );
}

function hmacReady() {
  const s = hmacSecret();
  return Boolean(s && s.length >= 32);
}

function signSid(sid) {
  if (!hmacReady()) throw new Error("PC_PROXY_HMAC_SECRET nieustawiony");
  const mac = crypto.createHmac("sha256", hmacSecret()).update(sid).digest("base64url");
  return `${sid}.${mac}`;
}

function verifyProxyCookie(raw) {
  if (!hmacReady()) return null;
  if (!raw || typeof raw !== "string") return null;
  const i = raw.lastIndexOf(".");
  if (i <= 0) return null;
  const sid = raw.slice(0, i);
  const mac = raw.slice(i + 1);
  const expect = crypto.createHmac("sha256", hmacSecret()).update(sid).digest("base64url");
  const a = Buffer.from(mac);
  const b = Buffer.from(expect);
  if (a.length !== b.length || !crypto.timingSafeEqual(a, b)) return null;
  if (!/^[A-Za-z0-9_-]{8,128}$/.test(sid)) return null;
  return sid;
}

function clientCookies(req) {
  return cookie.parse(req.headers.cookie || "");
}

async function loadJar(sid) {
  const snap = await db.ref(`pc_proxy_jars/${sid}`).get();
  if (!snap.exists()) return null;
  const v = snap.val() || {};
  if (v.expiresAt && Number(v.expiresAt) <= Date.now()) {
    await db.ref(`pc_proxy_jars/${sid}`).remove().catch(() => {});
    return null;
  }
  return {
    cookies: typeof v.cookies === "string" ? v.cookies : "",
    expiresAt: Number(v.expiresAt) || 0,
    sessionId: v.sessionId || ""
  };
}

async function saveJar(sid, cookiesHeader, expiresAt, sessionId) {
  await db.ref(`pc_proxy_jars/${sid}`).set({
    cookies: cookiesHeader,
    expiresAt,
    sessionId: sessionId || null,
    updatedAt: Date.now()
  });
}

/** Scal Set-Cookie w jarze transakcyjnie — unikaj wyścigu równoległych requestów checkout. */
async function mergeJarSetCookies(sid, setCookies, expiresAt, sessionId) {
  if (!setCookies || (Array.isArray(setCookies) && !setCookies.length)) return;
  const ref = db.ref(`pc_proxy_jars/${sid}`);
  await ref.transaction((cur) => {
    if (!cur || typeof cur !== "object") return;
    const map = parseCookieHeader(typeof cur.cookies === "string" ? cur.cookies : "");
    applySetCookie(map, setCookies);
    return {
      cookies: toCookieHeader(map),
      expiresAt: expiresAt || cur.expiresAt || null,
      sessionId: sessionId || cur.sessionId || null,
      updatedAt: Date.now()
    };
  });
}

/** POST /api/pc-session — bind decrypted Magento cookies to proxy jar */
exports.pcApi = onRequest(
  { cors: false, memory: "256MiB", timeoutSeconds: 30, secrets: [pcProxyHmacSecret] },
  async (req, res) => {
    if (req.method === "OPTIONS") {
      res.status(204).send("");
      return;
    }
    if (req.method !== "POST") {
      res.status(405).json({ error: "method" });
      return;
    }

    const path = String(req.path || req.url || "").split("?")[0];
    if (!/\/pc-session\/?$/.test(path)) {
      res.status(404).json({ error: "not_found", path });
      return;
    }

    let body = {};
    try {
      if (req.rawBody && Buffer.isBuffer(req.rawBody)) {
        body = JSON.parse(req.rawBody.toString("utf8") || "{}");
      } else if (typeof req.body === "string") {
        body = JSON.parse(req.body || "{}");
      } else if (req.body && typeof req.body === "object") {
        body = req.body;
      }
    } catch (_) {
      body = {};
    }

    const sessionId = String(body.sessionId || "").trim();
    const cookies = String(body.cookies || "").trim();
    if (!sessionId || !cookies) {
      res.status(400).json({ error: "missing_fields" });
      return;
    }

    // Audyt SEC: wymagaj zweryfikowanego tokenu Firebase właściciela sesji PC.
    // Strona PC wysyła idToken w body; akceptujemy też Authorization: Bearer.
    const authHeader = String(req.headers.authorization || "");
    const bearer = authHeader.startsWith("Bearer ") ? authHeader.slice(7).trim() : "";
    const idToken = String(body.idToken || bearer || "").trim();
    if (!idToken) {
      res.status(401).json({ error: "unauthorized" });
      return;
    }
    let callerUid;
    try {
      const decoded = await getAuth().verifyIdToken(idToken);
      callerUid = decoded.uid;
    } catch (e) {
      console.error("pcApi verifyIdToken", e && (e.code || e.message));
      res.status(401).json({ error: "unauthorized" });
      return;
    }
    if (cookies.length > 16000) {
      res.status(400).json({ error: "cookies_too_large" });
      return;
    }

    try {
      const snap = await db.ref(`pc_sessions/${sessionId}`).get();
      if (!snap.exists()) {
        res.status(404).json({ error: "session_missing" });
        return;
      }
      const st = snap.child("status").val();
      const expiresAt = Number(snap.child("expiresAt").val() || 0);
      const ownerUid = snap.child("pcUid").val() || snap.child("transmitterUid").val() || "";
      if (ownerUid && callerUid !== ownerUid) {
        res.status(403).json({ error: "forbidden" });
        return;
      }
      if (st !== "ready") {
        res.status(409).json({ error: "not_ready", status: st });
        return;
      }
      if (!expiresAt || expiresAt <= Date.now()) {
        res.status(410).json({ error: "expired" });
        return;
      }

      const sid = crypto.randomBytes(16).toString("hex");
      const jarExpiry = Math.min(expiresAt, Date.now() + 2 * 60 * 60 * 1000);
      await saveJar(sid, cookies, jarExpiry, sessionId);

      await db.ref(`pc_sessions/${sessionId}`).update({
        status: "consumed",
        payload: null,
        updatedAt: ServerValue.TIMESTAMP
      });

      const token = signSid(sid);
      // enter ustawi HttpOnly first-party (działa też przy cross-origin bind).
      res.status(200).json({
        ok: true,
        shopPath: `${PROXY_PREFIX}/enter?t=${encodeURIComponent(token)}`
      });
    } catch (e) {
      const requestId = crypto.randomBytes(6).toString("hex");
      console.error("pcApi", requestId, e && (e.code || e.message));
      res.status(500).json({ error: "server", requestId });
    }
  }
);

const HOP_BY_HOP = new Set([
  "connection",
  "keep-alive",
  "proxy-authenticate",
  "proxy-authorization",
  "te",
  "trailers",
  "transfer-encoding",
  "upgrade",
  "host",
  "content-length",
  "cookie",
  "accept-encoding"
]);

/** GET|POST /sklep/** — reverse proxy Magento with server-side cookie jar */
exports.pcProxy = onRequest(
  { cors: false, memory: "512MiB", timeoutSeconds: 60, secrets: [pcProxyHmacSecret] },
  async (req, res) => {
    try {
      const rawUrl = req.url || "/";
      let pathOnly = rawUrl.split("?")[0];
      if (pathOnly.startsWith(PROXY_PREFIX)) {
        pathOnly = pathOnly.slice(PROXY_PREFIX.length) || "/";
      }

      // /sklep/enter?t= — first-party cookie + redirect
      if (pathOnly === "/enter" || pathOnly === "/enter/") {
        res.setHeader("Cache-Control", "private");
        const q = new URL(rawUrl, "https://sklepunilever-app.web.app");
        const token = q.searchParams.get("t") || "";
        const enterSid = verifyProxyCookie(token);
        if (!enterSid) {
          res.status(400).send("Bad token");
          return;
        }
        const row = await loadJar(enterSid);
        if (!row) {
          res.status(410).send("Expired");
          return;
        }
        const maxAge = Math.max(60, Math.floor((row.expiresAt - Date.now()) / 1000));
        res.setHeader(
          "Set-Cookie",
          cookie.serialize(PROXY_COOKIE, token, {
            httpOnly: true,
            secure: true,
            sameSite: "Lax",
            path: "/",
            maxAge
          })
        );
        res.redirect(302, `${PROXY_PREFIX}/`);
        return;
      }

      const parsed = clientCookies(req);
      const sid = verifyProxyCookie(parsed[PROXY_COOKIE]);
      if (!sid) {
        res.setHeader("Cache-Control", "private");
        res.status(401).send(
          "<!doctype html><meta charset=utf-8><title>Sesja</title>" +
            "<p>Brak sesji proxy. Wróć do <a href=/>logowania PC</a> i zeskanuj kod.</p>"
        );
        return;
      }

      const jarRow = await loadJar(sid);
      if (!jarRow) {
        res.setHeader("Cache-Control", "private");
        res.status(401).send(
          "<!doctype html><meta charset=utf-8><title>Sesja</title>" +
            "<p>Sesja wygasła. Wróć do <a href=/>logowania PC</a>.</p>"
        );
        return;
      }

      // Strip /sklep prefix (rawUrl already captured above)
      let pathWithQuery = rawUrl;
      if (pathWithQuery.startsWith(PROXY_PREFIX)) {
        pathWithQuery = pathWithQuery.slice(PROXY_PREFIX.length) || "/";
      }
      if (!pathWithQuery.startsWith("/")) pathWithQuery = "/" + pathWithQuery;
      // uenc w ścieżce: zamień return URL na publiczny proxy (cart/add, checkout)
      pathWithQuery = rewriteOutgoingRequestUrl(pathWithQuery);

      const pathOnlyTarget = pathWithQuery.split("?")[0];
      const queryPart = pathWithQuery.includes("?")
        ? "?" + pathWithQuery.split("?").slice(1).join("?")
        : "";
      const target = magentoOrigin(pathOnlyTarget) + queryPart;

      const jarMap = parseCookieHeader(jarRow.cookies);
      const headers = {};
      for (const [k, v] of Object.entries(req.headers)) {
        if (!k || HOP_BY_HOP.has(k.toLowerCase())) continue;
        if (k.toLowerCase() === "set-cookie") continue;
        headers[k] = v;
      }
      headers["cookie"] = toCookieHeader(jarMap);
      headers["host"] = "sklepfirmowyunilever.pl";
      headers["accept-encoding"] = "identity";
      if (headers["referer"]) {
        headers["referer"] = toMagentoSideUrl(headers["referer"]);
      }
      if (headers["Referer"]) {
        headers["Referer"] = toMagentoSideUrl(headers["Referer"]);
      }
      if (headers["origin"]) {
        headers["origin"] = "https://sklepfirmowyunilever.pl";
      }
      if (headers["Origin"]) {
        headers["Origin"] = "https://sklepfirmowyunilever.pl";
      }

      const init = {
        method: req.method,
        headers,
        redirect: "manual"
      };

      if (req.method !== "GET" && req.method !== "HEAD") {
        let buf = null;
        if (Buffer.isBuffer(req.rawBody) && req.rawBody.length) {
          buf = req.rawBody;
        } else if (typeof req.body === "string" && req.body.length) {
          buf = Buffer.from(req.body);
        } else if (Buffer.isBuffer(req.body) && req.body.length) {
          buf = req.body;
        } else if (req.body && typeof req.body === "object") {
          const ct0 = String(req.headers["content-type"] || "");
          if (ct0.includes("application/json")) {
            buf = Buffer.from(JSON.stringify(req.body));
          } else if (ct0.includes("application/x-www-form-urlencoded")) {
            buf = Buffer.from(new URLSearchParams(req.body).toString());
          }
        }
        if (buf && buf.length) {
          buf = rewriteOutgoingBody(buf, req.headers["content-type"]);
          init.body = buf;
          headers["content-length"] = String(buf.length);
        } else if (/cart\/add|checkout/i.test(pathOnlyTarget)) {
          console.warn("pcProxy empty body", req.method, pathOnlyTarget);
        }
      }

      const upstream = await fetch(target, init);
      let setCookies = upstream.headers.getSetCookie
        ? upstream.headers.getSetCookie()
        : [];
      if (!setCookies.length) {
        const sc = upstream.headers.raw && upstream.headers.raw()["set-cookie"];
        if (sc) setCookies = sc;
      }
      if (setCookies && setCookies.length) {
        applySetCookie(jarMap, setCookies);
        await mergeJarSetCookies(
          sid,
          setCookies,
          jarRow.expiresAt,
          jarRow.sessionId
        );
      }

      const ct = upstream.headers.get("content-type") || "";
      const loc = upstream.headers.get("location");
      const formKey = jarMap.get("form_key") || "";
      const mageCacheSessid = jarMap.get("mage-cache-sessid") || "";
      const sectionDataIds = jarMap.get("section_data_ids") || "";

      for (const [k, v] of upstream.headers.entries()) {
        const lk = k.toLowerCase();
        if (
          lk === "set-cookie" ||
          lk === "content-encoding" ||
          lk === "content-length" ||
          lk === "transfer-encoding" ||
          lk === "content-security-policy" ||
          lk === "content-security-policy-report-only" ||
          lk === "x-frame-options" ||
          lk === "strict-transport-security"
        ) {
          continue;
        }
        if (lk === "location") {
          res.setHeader("location", rewriteLocation(loc));
          continue;
        }
        try {
          res.setHeader(k, v);
        } catch (_) {
          /* invalid header */
        }
      }

      const noStore =
        /section\/load|customer\/section/i.test(pathOnlyTarget) ||
        /cart\/add/i.test(pathOnlyTarget) ||
        /checkout\/cart\/?$/i.test(pathOnlyTarget) ||
        /json/i.test(ct);
      res.setHeader(
        "Cache-Control",
        noStore ? "private, no-store, max-age=0" : "private"
      );

      // CSP dla Magento przez proxy: Hostingowy nagłówek dla ** byłby za ciasny
      // (blokował 'unsafe-eval' Knockout/template -> EvalError, brak customer-data/cart).
      // Magento na własnej domenie działa bez tego nagłówka; tu ustawiamy permissive.
      res.setHeader(
        "Content-Security-Policy",
        "default-src 'self' data: blob: https:; script-src 'self' 'unsafe-inline' 'unsafe-eval' https:; style-src 'self' 'unsafe-inline' https:; img-src 'self' data: blob: https:; media-src 'self' data: blob: https:; font-src 'self' data: https:; connect-src 'self' https: wss:; frame-src 'self' https:; object-src 'none'; base-uri 'self'"
      );

      // Mostek cookies JS Magento (minicart / customer-data).
      const browserCookies = [];
      if (formKey) {
        browserCookies.push(
          cookie.serialize("form_key", formKey, {
            path: "/",
            secure: true,
            sameSite: "Lax",
            httpOnly: false,
            maxAge: 60 * 60 * 24
          })
        );
      }
      if (mageCacheSessid) {
        browserCookies.push(
          cookie.serialize("mage-cache-sessid", mageCacheSessid, {
            path: "/",
            secure: true,
            sameSite: "Lax",
            httpOnly: false,
            maxAge: 60 * 60 * 24
          })
        );
      }
      // Nie wstrzykuj section_data_ids z jara: przy pustym mage-cache-storage
      // Magento uznaje sekcje za świeże i minicart zostaje pusty do kliknięcia.
      if (browserCookies.length) {
        res.setHeader("set-cookie", browserCookies);
      }

      if (upstream.status >= 300 && upstream.status < 400 && loc) {
        res.status(upstream.status);
        res.setHeader("location", rewriteLocation(loc));
        res.end();
        return;
      }

      const buf = Buffer.from(await upstream.arrayBuffer());
      // Powrót po płatności: nawet dla odpowiedzi spoza shouldRewrite
      // (np. text/plain z redirectUrl PayU) przepisujemy absolutne URL-e Magento,
      // żeby użytkownik wrócił do /sklep/... zamiast na goły sklepfirmowyunilever.pl/access.
      const isPaymentReturn = /checkout|payment|payu|success/i.test(pathOnlyTarget + " " + ct);
      if (shouldRewrite(ct) || isPaymentReturn) {
        let text = buf.toString("utf8");
        if (shouldRewrite(ct)) {
          text = rewriteBodyText(text, {
            formKey,
            mageCacheSessid,
            sectionDataIds
          });
        } else {
          text = rewriteMagentoUrlsInText(text);
        }
        const out = Buffer.from(text, "utf8");
        res.status(upstream.status);
        res.setHeader("content-type", ct);
        res.setHeader("content-length", String(out.length));
        res.end(out);
        return;
      }

      res.status(upstream.status);
      res.setHeader("content-length", String(buf.length));
      res.end(buf);
    } catch (e) {
      console.error("pcProxy", e);
      res.status(502).send("Proxy error");
    }
  }
);
// FCM push: prosby parowania/logowania -> powiadomienie na telefon pracownika/rodziny.
const { onValueCreated, onValueWritten } = require("firebase-functions/v2/database");
const { getMessaging } = require("firebase-admin/messaging");
async function wyslijPush(token, tytul, tresc, kotwica) {
  if (!token) return;
  try {
    await getMessaging().send({ token, notification: { title: tytul, body: tresc }, data: { tytul, tresc, kotwica: kotwica || "" }, android: { priority: "high", notification: { channelId: "parowanie_prosby" } } });
  } catch (_) {}
}
exports.pushAccessRequest = onValueCreated({ ref: "/transmitters/{uid}/accessRequests/{reqId}", region: "europe-west1" }, async (event) => {
  const uid = event.params.uid; const reqId = event.params.reqId;
  const v = event.data && event.data.val ? event.data.val() : null;
  if (!v || v.status !== "pending") return;
  const snap = await db.ref(`transmitters/${uid}/fcmToken`).get();
  await wyslijPush(snap.val(), "Nowa prośba o dostęp", `${v.deviceName || "Urządzenie"} czeka na akceptację`, reqId);
});
exports.pushLoginRequest = onValueCreated({ ref: "/transmitters/{uid}/loginRequests/{reqId}", region: "europe-west1" }, async (event) => {
  const uid = event.params.uid; const reqId = event.params.reqId;
  const v = event.data && event.data.val ? event.data.val() : null;
  if (!v || v.status !== "pending") return;
  const snap = await db.ref(`transmitters/${uid}/fcmToken`).get();
  await wyslijPush(snap.val(), "Prośba o logowanie", `${v.deviceName || "Urządzenie"} chce wejść do sklepu`, reqId);
});
