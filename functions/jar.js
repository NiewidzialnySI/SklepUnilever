"use strict";

/** @param {string|null|undefined} header */
function parseCookieHeader(header) {
  const map = new Map();
  if (!header || typeof header !== "string") return map;
  for (const part of header.split(";")) {
    const i = part.indexOf("=");
    if (i <= 0) continue;
    const k = part.slice(0, i).trim();
    const v = part.slice(i + 1).trim();
    if (k) map.set(k, v);
  }
  return map;
}

/** @param {Map<string,string>} map */
function toCookieHeader(map) {
  return [...map.entries()].map(([k, v]) => `${k}=${v}`).join("; ");
}

/**
 * @param {Map<string,string>} map
 * @param {string|string[]|undefined} setCookie
 */
function applySetCookie(map, setCookie) {
  if (!setCookie) return;
  const list = Array.isArray(setCookie) ? setCookie : [setCookie];
  for (const sc of list) {
    if (!sc || typeof sc !== "string") continue;
    const first = sc.split(";")[0];
    const i = first.indexOf("=");
    if (i <= 0) continue;
    const k = first.slice(0, i).trim();
    const v = first.slice(i + 1).trim();
    if (!k) continue;
    if (/;\s*Max-Age=0\b/i.test(sc) || /;\s*Expires=[^;]*1970/i.test(sc)) {
      map.delete(k);
    } else {
      map.set(k, v);
    }
  }
}

module.exports = { parseCookieHeader, toCookieHeader, applySetCookie };
