/**
 * Cloudflare Worker — ten sam kontrakt co Firebase pcApi/pcProxy (gdy brak Blaze).
 * Jar w KV; weryfikacja sesji przez RTDB REST + Firebase ID token z PC.
 */
const PROXY_COOKIE = "pc_proxy";
const PROXY_PREFIX = "/sklep";

function b64url(buf) {
  const bytes = buf instanceof ArrayBuffer ? new Uint8Array(buf) : buf;
  let s = "";
  for (let i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

async function hmacSign(secret, sid) {
  const key = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const mac = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(sid));
  return b64url(mac);
}

async function signSid(secret, sid) {
  return `${sid}.${await hmacSign(secret, sid)}`;
}

async function verifyProxyCookie(secret, raw) {
  if (!raw) return null;
  const i = raw.lastIndexOf(".");
  if (i <= 0) return null;
  const sid = raw.slice(0, i);
  const mac = raw.slice(i + 1);
  const expect = await hmacSign(secret, sid);
  if (mac.length !== expect.length) return null;
  let ok = true;
  for (let j = 0; j < mac.length; j++) ok = ok && mac[j] === expect[j];
  if (!ok) return null;
  if (!/^[a-f0-9]{32}$/i.test(sid)) return null;
  return sid;
}

function parseCookieHeader(header) {
  const map = new Map();
  if (!header) return map;
  for (const part of header.split(";")) {
    const i = part.indexOf("=");
    if (i <= 0) continue;
    map.set(part.slice(0, i).trim(), part.slice(i + 1).trim());
  }
  return map;
}

function toCookieHeader(map) {
  return [...map.entries()].map(([k, v]) => `${k}=${v}`).join("; ");
}

function applySetCookie(map, setCookies) {
  for (const sc of setCookies || []) {
    const first = sc.split(";")[0];
    const i = first.indexOf("=");
    if (i <= 0) continue;
    const k = first.slice(0, i).trim();
    const v = first.slice(i + 1).trim();
    if (/;\s*Max-Age=0\b/i.test(sc) || /;\s*Expires=[^;]*1970/i.test(sc)) map.delete(k);
    else map.set(k, v);
  }
}

function toProxyPath(absoluteOrPath, magentoHost) {
  let s = String(absoluteOrPath || "").trim();
  if (s.startsWith("//")) s = "https:" + s;
  try {
    if (/^https?:\/\//i.test(s)) {
      const u = new URL(s);
      if (u.hostname.replace(/^www\./, "") !== magentoHost) return s;
      return PROXY_PREFIX + (u.pathname || "/") + u.search + u.hash;
    }
  } catch (_) {}
  if (s.startsWith(PROXY_PREFIX)) return s;
  if (s.startsWith("/")) return PROXY_PREFIX + s;
  return s;
}

function rewriteBodyText(text) {
  let out = text;
  out = out.replace(/https?:\/\/(?:www\.)?sklepfirmowyunilever\.pl/gi, PROXY_PREFIX);
  out = out.replace(/\/\/(?:www\.)?sklepfirmowyunilever\.pl/gi, PROXY_PREFIX);
  out = out.replace(
    /\b(href|src|action|poster|data-src)=(["'])\/(?!sklep\/)/gi,
    (_, attr, q) => `${attr}=${q}${PROXY_PREFIX}/`
  );
  out = out.replace(/url\(\s*(['"]?)\/(?!sklep\/)/gi, (m, q) => `url(${q}${PROXY_PREFIX}/`);
  return out;
}

function shouldRewrite(ct) {
  if (!ct) return false;
  const c = ct.toLowerCase();
  return (
    c.includes("text/html") ||
    c.includes("text/css") ||
    c.includes("javascript") ||
    c.includes("json") ||
    c.includes("text/plain") ||
    c.includes("xml")
  );
}

function getCookie(req, name) {
  const raw = req.headers.get("cookie") || "";
  const parts = raw.split(";");
  for (const p of parts) {
    const i = p.indexOf("=");
    if (i <= 0) continue;
    if (p.slice(0, i).trim() === name) return decodeURIComponent(p.slice(i + 1).trim());
  }
  return null;
}

async function handleBind(req, env) {
  if (req.method !== "POST") return json({ error: "method" }, 405);
  let body;
  try {
    body = await req.json();
  } catch (_) {
    return json({ error: "bad_json" }, 400);
  }
  const sessionId = String(body.sessionId || "").trim();
  const cookies = String(body.cookies || "").trim();
  const idToken = String(body.idToken || "").trim();
  if (!sessionId || !cookies || !idToken) return json({ error: "missing_fields" }, 400);
  if (cookies.length > 16000) return json({ error: "cookies_too_large" }, 400);

  const rtdb = env.RTDB_URL.replace(/\/$/, "");
  const snap = await fetch(
    `${rtdb}/pc_sessions/${encodeURIComponent(sessionId)}.json?auth=${encodeURIComponent(idToken)}`
  );
  if (!snap.ok) return json({ error: "session_fetch", status: snap.status }, 502);
  const data = await snap.json();
  if (!data) return json({ error: "session_missing" }, 404);
  if (data.status !== "ready") return json({ error: "not_ready", status: data.status }, 409);
  const expiresAt = Number(data.expiresAt || 0);
  if (!expiresAt || expiresAt <= Date.now()) return json({ error: "expired" }, 410);

  const sidBytes = new Uint8Array(16);
  crypto.getRandomValues(sidBytes);
  const sid = [...sidBytes].map((b) => b.toString(16).padStart(2, "0")).join("");
  const jarExpiry = Math.min(expiresAt, Date.now() + 2 * 60 * 60 * 1000);
  await env.JARS.put(
    sid,
    JSON.stringify({ cookies, expiresAt: jarExpiry, sessionId }),
    { expirationTtl: Math.max(60, Math.floor((jarExpiry - Date.now()) / 1000)) }
  );

  const token = await signSid(env.HMAC_SECRET, sid);
  // Token w URL enter — first-party Set-Cookie (bez cross-site fetch cookies).
  return new Response(
    JSON.stringify({
      ok: true,
      shopPath: `${PROXY_PREFIX}/enter?t=${encodeURIComponent(token)}`
    }),
    {
      status: 200,
      headers: {
        "content-type": "application/json",
        "access-control-allow-origin": "https://sklepunilever-app.web.app",
        "access-control-allow-credentials": "true",
        "access-control-allow-headers": "content-type",
        "access-control-allow-methods": "POST, OPTIONS"
      }
    }
  );
}

async function handleEnter(req, env, url) {
  const token = url.searchParams.get("t") || "";
  const sid = await verifyProxyCookie(env.HMAC_SECRET, token);
  if (!sid) {
    return new Response("Bad token", { status: 400 });
  }
  const raw = await env.JARS.get(sid);
  if (!raw) return new Response("Expired", { status: 410 });
  const jarRow = JSON.parse(raw);
  const maxAge = Math.max(60, Math.floor((Number(jarRow.expiresAt) - Date.now()) / 1000));
  return new Response(null, {
    status: 302,
    headers: {
      location: `${PROXY_PREFIX}/`,
      "set-cookie": `${PROXY_COOKIE}=${token}; Path=/; HttpOnly; Secure; SameSite=Lax; Max-Age=${maxAge}`
    }
  });
}

async function handleProxy(req, env, url) {
  const sid = await verifyProxyCookie(env.HMAC_SECRET, getCookie(req, PROXY_COOKIE));
  if (!sid) {
    return new Response(
      '<!doctype html><meta charset=utf-8><p>Brak sesji. Wróć do <a href="https://sklepunilever-app.web.app/">logowania</a>.</p>',
      { status: 401, headers: { "content-type": "text/html; charset=utf-8" } }
    );
  }
  const raw = await env.JARS.get(sid);
  if (!raw) {
    return new Response(
      '<!doctype html><meta charset=utf-8><p>Sesja wygasła. Wróć do <a href="https://sklepunilever-app.web.app/">logowania</a>.</p>',
      { status: 401, headers: { "content-type": "text/html; charset=utf-8" } }
    );
  }
  const jarRow = JSON.parse(raw);
  let pathWithQuery = url.pathname + url.search;
  if (pathWithQuery.startsWith(PROXY_PREFIX)) {
    pathWithQuery = pathWithQuery.slice(PROXY_PREFIX.length) || "/";
  }
  const target = `https://${env.MAGENTO_HOST}${pathWithQuery}`;
  const jarMap = parseCookieHeader(jarRow.cookies);

  const headers = new Headers();
  for (const [k, v] of req.headers) {
    const lk = k.toLowerCase();
    if (
      lk === "host" ||
      lk === "cookie" ||
      lk === "connection" ||
      lk === "content-length" ||
      lk === "accept-encoding"
    ) {
      continue;
    }
    headers.set(k, v);
  }
  headers.set("cookie", toCookieHeader(jarMap));
  headers.set("host", env.MAGENTO_HOST);
  headers.set("accept-encoding", "identity");

  const init = { method: req.method, headers, redirect: "manual" };
  if (req.method !== "GET" && req.method !== "HEAD") {
    init.body = await req.arrayBuffer();
  }

  const upstream = await fetch(target, init);
  applySetCookie(jarMap, upstream.headers.getSetCookie());
  const newHeader = toCookieHeader(jarMap);
  if (newHeader !== jarRow.cookies) {
    jarRow.cookies = newHeader;
    const ttl = Math.max(60, Math.floor((jarRow.expiresAt - Date.now()) / 1000));
    await env.JARS.put(sid, JSON.stringify(jarRow), { expirationTtl: ttl });
  }

  const ct = upstream.headers.get("content-type") || "";
  const loc = upstream.headers.get("location");
  const outHeaders = new Headers();
  for (const [k, v] of upstream.headers) {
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
      outHeaders.set("location", toProxyPath(loc, env.MAGENTO_HOST));
      continue;
    }
    outHeaders.set(k, v);
  }

  if (upstream.status >= 300 && upstream.status < 400 && loc) {
    outHeaders.set("location", toProxyPath(loc, env.MAGENTO_HOST));
    return new Response(null, { status: upstream.status, headers: outHeaders });
  }

  const buf = await upstream.arrayBuffer();
  if (shouldRewrite(ct)) {
    const text = rewriteBodyText(new TextDecoder().decode(buf));
    outHeaders.set("content-type", ct);
    return new Response(text, { status: upstream.status, headers: outHeaders });
  }
  return new Response(buf, { status: upstream.status, headers: outHeaders });
}

function json(obj, status) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: {
      "content-type": "application/json",
      "access-control-allow-origin": "https://sklepunilever-app.web.app",
      "access-control-allow-credentials": "true"
    }
  });
}

function corsPreflight() {
  return new Response(null, {
    status: 204,
    headers: {
      "access-control-allow-origin": "https://sklepunilever-app.web.app",
      "access-control-allow-credentials": "true",
      "access-control-allow-headers": "content-type",
      "access-control-allow-methods": "POST, OPTIONS",
      "access-control-max-age": "86400"
    }
  });
}

export default {
  async fetch(req, env) {
    const url = new URL(req.url);
    if (req.method === "OPTIONS") return corsPreflight();
    if (url.pathname === "/api/pc-session" || url.pathname === "/api/pc-session/") {
      return handleBind(req, env);
    }
    if (url.pathname === `${PROXY_PREFIX}/enter`) {
      return handleEnter(req, env, url);
    }
    if (url.pathname === PROXY_PREFIX || url.pathname.startsWith(PROXY_PREFIX + "/")) {
      return handleProxy(req, env, url);
    }
    return new Response("ok", { status: 200 });
  }
};
