"use strict";

/**
 * Lokalny / tunelowy proxy (Spark-safe): RTDB REST + idToken, jar w pamięci.
 * Kontrakt jak pcApi/pcProxy — pod cloudflared quick tunnel.
 */
const http = require("http");
const crypto = require("crypto");
const { parseCookieHeader, toCookieHeader, applySetCookie } = require("./jar");
const {
  PROXY_PREFIX,
  MAGENTO_HOST,
  magentoOrigin,
  rewriteLocation,
  rewriteBodyText,
  rewriteOutgoingRequestUrl,
  rewriteOutgoingBody,
  toMagentoSideUrl,
  shouldRewrite
} = require("./rewrite");

const PORT = Number(process.env.PORT || 8787);
// Audyt: sekret WYŁĄCZNIE ze środowiska (brak hasła w kodzie). Lokalnie: ustaw zmienną
// PC_PROXY_HMAC_SECRET w functions/.env.local (plik ignorowany przez git).
const HMAC_SECRET = process.env.PC_PROXY_HMAC_SECRET || "";
if (!HMAC_SECRET || HMAC_SECRET.length < 32) {
  console.warn(
    "PC_PROXY_HMAC_SECRET nieustawiony lub za krótki (min. 32 znaki) — ustaw go w functions/.env.local. Proxy działa, ale tokeny nie będą podpisywane."
  );
}
const RTDB_URL =
  process.env.RTDB_URL ||
  "https://sklepunilever-app-default-rtdb.europe-west1.firebasedatabase.app";
const ALLOW_ORIGIN =
  process.env.ALLOW_ORIGIN || "https://sklepunilever-app.web.app";
const PROXY_COOKIE = "__session";

/** @type {Map<string, {cookies:string, expiresAt:number, sessionId:string}>} */
const jars = new Map();

function signSid(sid) {
  const mac = crypto.createHmac("sha256", HMAC_SECRET).update(sid).digest("base64url");
  return `${sid}.${mac}`;
}

function verifyProxyCookie(raw) {
  if (!raw || typeof raw !== "string") return null;
  const i = raw.lastIndexOf(".");
  if (i <= 0) return null;
  const sid = raw.slice(0, i);
  const mac = raw.slice(i + 1);
  const expect = crypto.createHmac("sha256", HMAC_SECRET).update(sid).digest("base64url");
  const a = Buffer.from(mac);
  const b = Buffer.from(expect);
  if (a.length !== b.length || !crypto.timingSafeEqual(a, b)) return null;
  if (!/^[a-f0-9]{32}$/i.test(sid)) return null;
  return sid;
}

function parseCookies(header) {
  const out = {};
  if (!header) return out;
  for (const p of header.split(";")) {
    const i = p.indexOf("=");
    if (i <= 0) continue;
    out[p.slice(0, i).trim()] = decodeURIComponent(p.slice(i + 1).trim());
  }
  return out;
}

function sendJson(res, status, obj, extraHeaders) {
  const body = JSON.stringify(obj);
  res.writeHead(status, {
    "content-type": "application/json",
    "access-control-allow-origin": ALLOW_ORIGIN,
    "access-control-allow-headers": "content-type",
    "access-control-allow-methods": "POST, OPTIONS",
    "content-length": Buffer.byteLength(body),
    ...(extraHeaders || {})
  });
  res.end(body);
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    req.on("data", (c) => chunks.push(c));
    req.on("end", () => resolve(Buffer.concat(chunks)));
    req.on("error", reject);
  });
}

async function handleBind(req, res) {
  const raw = await readBody(req);
  let body = {};
  try {
    body = JSON.parse(raw.toString("utf8") || "{}");
  } catch (_) {
    return sendJson(res, 400, { error: "bad_json" });
  }
  const sessionId = String(body.sessionId || "").trim();
  const cookies = String(body.cookies || "").trim();
  const idToken = String(body.idToken || "").trim();
  if (!sessionId || !cookies || !idToken) {
    return sendJson(res, 400, { error: "missing_fields" });
  }

  const snap = await fetch(
    `${RTDB_URL.replace(/\/$/, "")}/pc_sessions/${encodeURIComponent(sessionId)}.json?auth=${encodeURIComponent(idToken)}`
  );
  if (!snap.ok) return sendJson(res, 502, { error: "session_fetch", status: snap.status });
  const data = await snap.json();
  if (!data) return sendJson(res, 404, { error: "session_missing" });
  if (data.status !== "ready") {
    return sendJson(res, 409, { error: "not_ready", status: data.status });
  }
  const expiresAt = Number(data.expiresAt || 0);
  if (!expiresAt || expiresAt <= Date.now()) {
    return sendJson(res, 410, { error: "expired" });
  }

  const sid = crypto.randomBytes(16).toString("hex");
  const jarExpiry = Math.min(expiresAt, Date.now() + 2 * 60 * 60 * 1000);
  jars.set(sid, { cookies, expiresAt: jarExpiry, sessionId });
  const token = signSid(sid);
  return sendJson(res, 200, {
    ok: true,
    shopPath: `${PROXY_PREFIX}/enter?t=${encodeURIComponent(token)}`
  });
}

async function handleEnter(req, res, url) {
  const token = url.searchParams.get("t") || "";
  const sid = verifyProxyCookie(token);
  if (!sid || !jars.has(sid)) {
    res.writeHead(400, { "content-type": "text/plain" });
    res.end("Bad token");
    return;
  }
  const row = jars.get(sid);
  const maxAge = Math.max(60, Math.floor((row.expiresAt - Date.now()) / 1000));
  res.writeHead(302, {
    location: `${PROXY_PREFIX}/`,
    "set-cookie": `${PROXY_COOKIE}=${token}; Path=/; HttpOnly; Secure; SameSite=Lax; Max-Age=${maxAge}`
  });
  res.end();
}

async function handleProxy(req, res, url) {
  const sid = verifyProxyCookie(parseCookies(req.headers.cookie)[PROXY_COOKIE]);
  if (!sid || !jars.has(sid)) {
    res.writeHead(401, { "content-type": "text/html; charset=utf-8" });
    res.end(
      '<!doctype html><meta charset=utf-8><p>Brak sesji. <a href="https://sklepunilever-app.web.app/">Logowanie</a></p>'
    );
    return;
  }
  const jarRow = jars.get(sid);
  if (jarRow.expiresAt <= Date.now()) {
    jars.delete(sid);
    res.writeHead(401, { "content-type": "text/plain" });
    res.end("Expired");
    return;
  }

  let pathWithQuery = url.pathname + url.search;
  if (pathWithQuery.startsWith(PROXY_PREFIX)) {
    pathWithQuery = pathWithQuery.slice(PROXY_PREFIX.length) || "/";
  }
  pathWithQuery = rewriteOutgoingRequestUrl(pathWithQuery);
  const target =
    magentoOrigin(pathWithQuery.split("?")[0]) +
    (pathWithQuery.includes("?")
      ? "?" + pathWithQuery.split("?").slice(1).join("?")
      : "");

  const jarMap = parseCookieHeader(jarRow.cookies);
  const headers = {
    cookie: toCookieHeader(jarMap),
    host: MAGENTO_HOST,
    "accept-encoding": "identity",
    "user-agent": req.headers["user-agent"] || "SklepPcProxy/1.0"
  };
  if (req.headers.accept) headers.accept = req.headers.accept;
  if (req.headers["content-type"]) headers["content-type"] = req.headers["content-type"];
  if (req.headers.referer) headers.referer = toMagentoSideUrl(req.headers.referer);
  if (req.headers.origin) headers.origin = `https://${MAGENTO_HOST}`;

  const init = { method: req.method, headers, redirect: "manual" };
  if (req.method !== "GET" && req.method !== "HEAD") {
    let body = await readBody(req);
    body = rewriteOutgoingBody(body, req.headers["content-type"]);
    init.body = body;
  }

  const upstream = await fetch(target, init);
  const setCookies = upstream.headers.getSetCookie ? upstream.headers.getSetCookie() : [];
  applySetCookie(jarMap, setCookies);
  jarRow.cookies = toCookieHeader(jarMap);

  const ct = upstream.headers.get("content-type") || "";
  const loc = upstream.headers.get("location");
  const outHeaders = {};
  upstream.headers.forEach((v, k) => {
    const lk = k.toLowerCase();
    if (
      [
        "set-cookie",
        "content-encoding",
        "content-length",
        "transfer-encoding",
        "content-security-policy",
        "content-security-policy-report-only",
        "x-frame-options",
        "strict-transport-security"
      ].includes(lk)
    ) {
      return;
    }
    if (lk === "location") outHeaders.location = rewriteLocation(loc);
    else outHeaders[k] = v;
  });

  if (upstream.status >= 300 && upstream.status < 400 && loc) {
    outHeaders.location = rewriteLocation(loc);
    res.writeHead(upstream.status, outHeaders);
    res.end();
    return;
  }

  const buf = Buffer.from(await upstream.arrayBuffer());
  if (shouldRewrite(ct)) {
    const text = rewriteBodyText(buf.toString("utf8"));
    const out = Buffer.from(text, "utf8");
    outHeaders["content-type"] = ct;
    outHeaders["content-length"] = String(out.length);
    res.writeHead(upstream.status, outHeaders);
    res.end(out);
    return;
  }
  outHeaders["content-length"] = String(buf.length);
  res.writeHead(upstream.status, outHeaders);
  res.end(buf);
}

const server = http.createServer(async (req, res) => {
  try {
    const url = new URL(req.url || "/", `http://127.0.0.1:${PORT}`);
    if (req.method === "OPTIONS") {
      res.writeHead(204, {
        "access-control-allow-origin": ALLOW_ORIGIN,
        "access-control-allow-headers": "content-type",
        "access-control-allow-methods": "POST, OPTIONS"
      });
      res.end();
      return;
    }
    if (url.pathname === "/api/pc-session") {
      if (req.method !== "POST") return sendJson(res, 405, { error: "method" });
      return handleBind(req, res);
    }
    if (url.pathname === `${PROXY_PREFIX}/enter`) {
      return handleEnter(req, res, url);
    }
    if (url.pathname === PROXY_PREFIX || url.pathname.startsWith(PROXY_PREFIX + "/")) {
      return handleProxy(req, res, url);
    }
    res.writeHead(200, { "content-type": "text/plain" });
    res.end("sklep-pc-proxy local");
  } catch (e) {
    console.error(e);
    res.writeHead(500, { "content-type": "text/plain" });
    res.end("error");
  }
});

server.listen(PORT, () => {
  console.log(`pc-proxy listening on http://127.0.0.1:${PORT}`);
  if (process.env.SMOKE_JAR === "1") {
    const sid = crypto.randomBytes(16).toString("hex");
    jars.set(sid, {
      cookies: process.env.SMOKE_COOKIES || "",
      expiresAt: Date.now() + 60 * 60 * 1000,
      sessionId: "smoke"
    });
    const token = signSid(sid);
    console.log(`SMOKE_ENTER=${PROXY_PREFIX}/enter?t=${encodeURIComponent(token)}`);
  }
});
