"use strict";

const MAGENTO_HOST = "sklepfirmowyunilever.pl";
const PROXY_PREFIX = "/sklep";
const PROXY_PUBLIC_ORIGIN =
  process.env.PROXY_PUBLIC_ORIGIN || "https://sklepunilever-app.web.app";
const PROXY_PUBLIC_BASE = PROXY_PUBLIC_ORIGIN.replace(/\/$/, "") + PROXY_PREFIX;

/** Zewnętrzne bramki — Location zostawiamy bez /sklep (PayU, banki). */
const EXTERNAL_PAY_HOST_RE =
  /(?:^|\.)((?:secure\.)?payu\.(?:com|pl)|przelewy24\.pl|p24\.pl|paypal\.com|blik\.|dotpay\.pl|tpay\.com|cardinalcommerce\.com)$/i;

function magentoOrigin(urlPath) {
  const p = urlPath.startsWith("/") ? urlPath : `/${urlPath}`;
  return `https://${MAGENTO_HOST}${p}`;
}

/** Magento\Framework\Url\Encoder */
function magentoEncodeUrl(url) {
  return Buffer.from(String(url), "utf8")
    .toString("base64")
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/g, (m) => "~".repeat(m.length));
}

function magentoDecodeUrl(uenc) {
  try {
    let s = String(uenc).replace(/~/g, "=").replace(/-/g, "+").replace(/_/g, "/");
    while (s.length % 4) s += "=";
    return Buffer.from(s, "base64").toString("utf8");
  } catch (_) {
    return "";
  }
}

function isMagentoHost(hostname) {
  return String(hostname || "")
    .replace(/^www\./i, "")
    .toLowerCase() === MAGENTO_HOST;
}

function isExternalPayHost(hostname) {
  return EXTERNAL_PAY_HOST_RE.test(String(hostname || "").toLowerCase());
}

/** Magento absolute / path → public proxy URL (dla uenc / PayU return). */
function toProxyPublicUrl(absoluteOrPath) {
  if (!absoluteOrPath) return PROXY_PUBLIC_BASE + "/";
  let s = String(absoluteOrPath).trim();
  if (s.startsWith("//")) s = "https:" + s;
  try {
    if (/^https?:\/\//i.test(s)) {
      const u = new URL(s);
      if (!isMagentoHost(u.hostname)) return s;
      return PROXY_PUBLIC_BASE + (u.pathname || "/") + u.search + u.hash;
    }
  } catch (_) {
    /* fall through */
  }
  if (s.startsWith(PROXY_PUBLIC_BASE)) return s;
  if (s.startsWith(PROXY_PREFIX + "/") || s === PROXY_PREFIX) {
    return PROXY_PUBLIC_ORIGIN.replace(/\/$/, "") + s;
  }
  if (s.startsWith("/")) return PROXY_PUBLIC_BASE + s;
  return s;
}

/** Absolute Magento URL → /sklep/... (nawigacja same-origin). */
function toProxyPath(absoluteOrPath) {
  if (!absoluteOrPath) return PROXY_PREFIX + "/";
  let s = String(absoluteOrPath).trim();
  if (s.startsWith("//")) s = "https:" + s;
  try {
    if (/^https?:\/\//i.test(s)) {
      const u = new URL(s);
      if (!isMagentoHost(u.hostname)) return s;
      return PROXY_PREFIX + (u.pathname || "/") + u.search + u.hash;
    }
  } catch (_) {
    /* fall through */
  }
  if (s.startsWith(PROXY_PREFIX + "/") || s === PROXY_PREFIX) return s;
  if (s.startsWith("/")) return PROXY_PREFIX + s;
  return s;
}

/** Location: Magento → /sklep; PayU/bank → bez zmian. */
function rewriteLocation(loc) {
  if (!loc) return loc;
  try {
    if (/^https?:\/\//i.test(loc) || loc.startsWith("//")) {
      const abs = loc.startsWith("//") ? "https:" + loc : loc;
      const u = new URL(abs);
      if (isExternalPayHost(u.hostname)) return abs;
      if (!isMagentoHost(u.hostname)) return abs;
      // Powrót po płatności (PayU redirectuje zwykle na /checkout/onepage/success
      // albo /access) MUSI zostać w proxy — nigdy goły sklepfirmowyunilever.pl.
      const path = u.pathname || "/";
      const rewritten = PROXY_PREFIX + path + u.search + u.hash;
      return rewritten;
    }
  } catch (_) {
    /* fall through */
  }
  return toProxyPath(loc);
}

/**
 * Przepisuje absolutne adresy Magento w treści (HTML/JSON/meta refresh)
 * na publiczne URL-e proxy. Używane także dla odpowiedzi płatności,
 * żeby `redirectUrl` PayU wracał do /sklep/checkout/... zamiast /access.
 */
function rewriteMagentoUrlsInText(text) {
  if (!text || typeof text !== "string") return text;
  let out = text;
  // meta refresh: url=https://sklepfirmowyunilever.pl/access
  out = out.replace(
    /(url\s*=\s*['"]?)https?:\/\/(?:www\.)?sklepfirmowyunilever\.pl/gi,
    `$1${PROXY_PUBLIC_BASE}`
  );
  // absolutne URL-e Magento w cudzysłowach / JSON-ach
  out = out.replace(
    /https?:\/\/(?:www\.)?sklepfirmowyunilever\.pl/gi,
    PROXY_PUBLIC_BASE
  );
  return out;
}

/**
 * Magento trzyma return URL w /uenc/BASE64~ — bez przepisywania
 * cart/add i checkout wracają na goły sklepfirmowyunilever.pl.
 */
function rewriteUencValue(enc) {
  const decoded = magentoDecodeUrl(enc);
  if (!decoded) return enc;
  let next = decoded;
  if (/sklepfirmowyunilever\.pl/i.test(decoded)) {
    next = toProxyPublicUrl(decoded);
  } else if (decoded.startsWith("/") && !decoded.startsWith(PROXY_PREFIX)) {
    next = toProxyPublicUrl(decoded);
  } else if (
    decoded.indexOf(PROXY_PUBLIC_ORIGIN) < 0 &&
    /^https?:\/\/sklepunilever-app\.web\.app(?!\/sklep)/i.test(decoded)
  ) {
    next = decoded.replace(
      /^https?:\/\/sklepunilever-app\.web\.app/i,
      PROXY_PUBLIC_BASE
    );
  }
  if (next === decoded) return enc;
  return magentoEncodeUrl(next);
}

function rewriteUencInText(text) {
  if (!text || text.indexOf("uenc") < 0) return text;
  return text.replace(
    /(\/uenc\/|uenc%2F|uenc=)([A-Za-z0-9._~+-]+)/gi,
    (full, prefix, enc) => {
      const clean = enc.replace(/%2F/gi, "").trim();
      if (clean.length < 8) return full;
      return prefix + rewriteUencValue(clean);
    }
  );
}

/** Referer/Origin z web.app/sklep → Magento (form_key / CSRF). */
function toMagentoSideUrl(url) {
  if (!url) return url;
  return String(url)
    .replace(
      /https?:\/\/sklepunilever-app\.web\.app\/sklep/gi,
      `https://${MAGENTO_HOST}`
    )
    .replace(
      /https?:\/\/sklepunilever-app\.web\.app(?!\/)/gi,
      `https://${MAGENTO_HOST}`
    );
}

/** Magento data-mage-init: https\u003A\u002F\u002Fsklep… */
function toMagentoJsonUnicodeUrl(url) {
  return String(url).replace(/[:/.]/g, (ch) => {
    if (ch === ":") return "\\u003A";
    if (ch === "/") return "\\u002F";
    if (ch === ".") return "\\u002E";
    return ch;
  });
}

function rewriteUnicodeEscapedMagentoUrls(text) {
  if (!text || text.indexOf("sklepfirmowyunilever") < 0) return text;
  // https\u003A\u002F\u002Fsklepfirmowyunilever.pl\u002Fcheckout\u002F
  // (kropka w .pl bywa literałem; : i / są \uXXXX)
  return text.replace(
    /https\\u003A\\u002F\\u002F(?:www\\u002E|www\.)?sklepfirmowyunilever(?:\\u002E|\.)pl((?:\\u[0-9A-Fa-f]{4})*)/gi,
    (_, pathEsc) => {
      const path = String(pathEsc || "").replace(/\\u([0-9A-Fa-f]{4})/gi, (__, h) =>
        String.fromCharCode(parseInt(h, 16))
      );
      const abs =
        PROXY_PUBLIC_BASE + (path.startsWith("/") ? path : path ? "/" + path : "/");
      return toMagentoJsonUnicodeUrl(abs);
    }
  );
}

/**
 * Magento JS czyta form_key z document.cookie — bez mostka AJAX koszyka pada.
 * @param {string} text
 * @param {{formKey?: string, mageCacheSessid?: string}} [bridge]
 */
function rewriteBodyText(text, bridge) {
  if (!text) return text;
  let out = text;
  bridge = bridge || {};

  out = rewriteUencInText(out);
  out = rewriteUnicodeEscapedMagentoUrls(out);

  // JSON-escaped slashes: https:\/\/sklepfirmowyunilever.pl\/checkout\/
  out = out.replace(
    /https:\\\/\\\/(?:www\.)?sklepfirmowyunilever\.pl((?:\\\/|[^"'\\\s<>])*)/gi,
    (_, rest) => {
      const path = String(rest || "").replace(/\\\//g, "/");
      return toProxyPublicUrl(`https://${MAGENTO_HOST}${path}`).replace(/\//g, "\\/");
    }
  );

  out = out.replace(/https?:\/\/(?:www\.)?sklepfirmowyunilever\.pl/gi, PROXY_PREFIX);
  out = out.replace(/\/\/(?:www\.)?sklepfirmowyunilever\.pl/gi, PROXY_PREFIX);

  out = out.replace(
    /\b(href|src|action|poster|data-src|data-action|formaction)=(["'])\/(?!sklep\/)/gi,
    (_, attr, q) => `${attr}=${q}${PROXY_PREFIX}/`
  );

  // Tylko CSS url(...). Flaga /i psuła Magento JS: createUrl('/ → createurl('/sklep/
  out = out.replace(
    /(^|[^A-Za-z0-9_$])url\(\s*(['"]?)\/(?!sklep\/)/g,
    (_, pre, q) => `${pre}url(${q}${PROXY_PREFIX}/`
  );
  // Naprawa uszkodzonych identyfikatorów z wcześniejszego /i (cache CDN / stare odpowiedzi)
  out = out.replace(/\bcreateurl\s*\(\s*(['"])\/sklep\//g, "createUrl($1/");
  out = out.replace(/\bcreateurl\s*\(/g, "createUrl(");

  // Magento checkout / PayU często trzyma absolutne continueUrl w JSON
  out = out.replace(
    /("|')(https?:\/\/(?:www\.)?sklepfirmowyunilever\.pl[^"']*)("|')/gi,
    (_, a, url, b) => a + toProxyPublicUrl(url) + b
  );

  out = out.replace(
    /("baseUrl"\s*:\s*")https?:\/\/(?:www\.)?sklepfirmowyunilever\.pl\/?/gi,
    `$1${PROXY_PUBLIC_BASE}/`
  );
  out = out.replace(
    /(BASE_URL\s*=\s*["'])https?:\/\/(?:www\.)?sklepfirmowyunilever\.pl\/?/gi,
    `$1${PROXY_PUBLIC_BASE}/`
  );

  out = rewriteUencInText(out);
  out = rewriteUnicodeEscapedMagentoUrls(out);

  // sectionLoadUrl / checkoutConfig — zawsze publiczny proxy
  out = out.replace(
    /("sectionLoadUrl"\s*:\s*")[^"]*(")/gi,
    `$1${PROXY_PUBLIC_BASE}/customer/section/load/$2`
  );
  out = out.replace(
    /(&quot;sectionLoadUrl&quot;\s*:\s*&quot;)[^&]*(&quot;)/gi,
    `$1${PROXY_PUBLIC_BASE}/customer/section/load/$2`
  );

  if (/<head[\s>]/i.test(out) && out.indexOf("data-pc-proxy-base") < 0) {
    const fk = bridge.formKey ? String(bridge.formKey) : "";
    const mcs = bridge.mageCacheSessid ? String(bridge.mageCacheSessid) : "";
    const sdi = bridge.sectionDataIds ? String(bridge.sectionDataIds) : "";
    const boot =
      `<script data-pc-proxy-base="1">(function(){try{` +
      `var b=${JSON.stringify(PROXY_PUBLIC_BASE + "/")};` +
      `var p=${JSON.stringify(PROXY_PREFIX)};` +
      `var fk=${JSON.stringify(fk)};` +
      `var mcs=${JSON.stringify(mcs)};` +
      `var sdi=${JSON.stringify(sdi)};` +
      `window.BASE_URL=b;` +
      `var isCheckout=/^\\/sklep\\/checkout(?:\\/|$)/.test(location.pathname||"");` +
      `var didClear=false;` +
      // boot4: section_data_ids={} + pusty LS = Magento NIE ładuje cart; reload dopiero po mageReady
      // boot6: jednorazowe czyszczenie przy przejściu z boot5 (stary cache koszyka).
      `try{if(!sessionStorage.getItem("pc_proxy_boot6")){localStorage.removeItem("mage-cache-storage");localStorage.removeItem("mage-cache-storage-section-invalidation");sessionStorage.removeItem("mage-cache-storage");sessionStorage.setItem("pc_proxy_boot6","1");didClear=true;}}catch(e){}` +
      `function setC(n,v){if(v==null||v==="")return;document.cookie=n+"="+encodeURIComponent(v)+"; path=/; Secure; SameSite=Lax";}` +
      `function delC(n){document.cookie=n+"=; path=/; Max-Age=0; Secure; SameSite=Lax";}` +
      `setC("form_key",fk);setC("mage-cache-sessid",mcs||"true");` +
      `delC("mage-cache-storage");delC("mage-cache-storage-section-invalidation");` +
      // Audyt koszyka: wymuś pobranie sekcji z serwera (stary section_data_ids
      // z jara sprawiał, że Magento uznawało cart za świeży i nie wołało section/load).
      `try{var __sdi={cart:0,messages:0,customer:0,"directory-data":0};setC("section_data_ids",JSON.stringify(__sdi));}catch(e){}` +
      `if(didClear){` +
      `setC("section_data_ids",JSON.stringify({cart:1,messages:1,customer:1,"directory-data":1,wishlist:1,"compare-products":1,"recently_viewed_product":1,"recently_compared_product":1,product_data_storage:1,captcha:1,persistent:1,review:1,"instant-purchase":1}));` +
      `}else if(sdi&&sdi!=="{}"&&sdi!=="%7B%7D"){setC("section_data_ids",sdi);}` +
      `function syncFk(){if(!fk)return;document.querySelectorAll('input[name="form_key"]').forEach(function(i){i.value=fk;});}` +
      `function fix(u){if(!u)return u;u=String(u);` +
      `if(/sklepfirmowyunilever\\.pl/i.test(u)){try{var x=new URL(u,location.origin);return p+(x.pathname||"/")+x.search+x.hash;}catch(e){return u.replace(/https?:\\/\\/(?:www\\.)?sklepfirmowyunilever\\.pl/gi,p);}}` +
      `if(u.charAt(0)==="/"&&u.indexOf(p+"/")!==0&&u!==p)return p+u;return u;}` +
      `function walkFix(o){if(!o||typeof o!=="object")return false;var ch=false;Object.keys(o).forEach(function(k){` +
      `if(typeof o[k]==="string"&&(/sklepfirmowyunilever\\.pl/i.test(o[k])||k==="sectionLoadUrl"||k==="checkoutUrl"||k==="cartUrl"||k==="baseUrl")){o[k]=fix(o[k]);if(k==="sectionLoadUrl")o[k]=p+"/customer/section/load/";ch=true;}` +
      `else if(o[k]&&typeof o[k]==="object"){if(walkFix(o[k]))ch=true;}});return ch;}` +
      `function fixMageInit(root){` +
      `(root||document).querySelectorAll("[data-mage-init]").forEach(function(el){` +
      `var raw=el.getAttribute("data-mage-init");if(!raw)return;` +
      `if(raw.indexOf("sklepfirmowyunilever")<0&&raw.indexOf("sectionLoadUrl")<0&&raw.indexOf("checkoutUrl")<0)return;` +
      `try{var cfg=JSON.parse(raw);if(walkFix(cfg))el.setAttribute("data-mage-init",JSON.stringify(cfg));}catch(e){}});}` +
      `function patchCheckoutConfig(){try{` +
      `if(window.checkoutConfig){walkFix(window.checkoutConfig);}` +
      `if(window.customerData){walkFix(window.customerData);}` +
      `}catch(e){}}` +
      `function mageReady(){try{return !!(window.require&&require.s&&require.s.contexts&&require.s.contexts._&&require.s.contexts._.config&&require.s.contexts._.config.baseUrl);}catch(e){return false;}}` +
      `function reloadCart(tryN){tryN=tryN||0;try{` +
      `if(!mageReady()){if(tryN<80)setTimeout(function(){reloadCart(tryN+1);},250);return;}` +
      `require(["Magento_Customer/js/customer-data"],function(cd){try{` +
      `cd.invalidate(["cart","messages","directory-data","customer"]);` +
      `var d=cd.reload(["cart","messages","customer"],true);` +
      `var again=function(){try{var c=cd.get("cart")();if(!c||c.data_id==null){if(tryN<20)setTimeout(function(){reloadCart(tryN+1);},700);}}catch(e){}};` +
      `if(d&&typeof d.always==="function"){d.always(again);}else{setTimeout(again,900);}` +
      `}catch(e){if(tryN<80)setTimeout(function(){reloadCart(tryN+1);},300);}},function(){if(tryN<80)setTimeout(function(){reloadCart(tryN+1);},300);});` +
      `}catch(e){if(tryN<80)setTimeout(function(){reloadCart(tryN+1);},250);}}` +
      `syncFk();fixMageInit(document);patchCheckoutConfig();` +
      `var isCartPage=/^\\/sklep\\/checkout\\/cart\\/?$/.test(location.pathname||"");` +
      `function scheduleCartReload(){if(isCheckout&&!isCartPage)return;setTimeout(function(){reloadCart(0);},500);setTimeout(function(){reloadCart(0);},2000);setTimeout(function(){reloadCart(0);},4500);}` +
      // Audyt koszyka: reload MUSI iść na KAŻDEJ stronie (nie tylko przy didClear),
      // inaczej minicart pokazuje starą liczbę z localStorage.
      `document.addEventListener("DOMContentLoaded",function(){syncFk();fixMageInit(document);patchCheckoutConfig();scheduleCartReload();});` +
      `if(document.readyState!=="loading"){scheduleCartReload();}` +
      // Po udanym cart/add (XHR/fetch) odśwież sekcję cart od razu — harmonogram
      // 500/2000/4500 ms nie łapie dodania późniejszego niż ostatnia próba.
      `function czyCartAdd(u){try{return !!u&&(String(u).indexOf("/checkout/cart/add")>=0||String(u).indexOf("/cart/add")>=0);}catch(e){return false;}}` +
      `document.addEventListener("click",function(ev){try{var t=ev.target;var b=t&&t.closest&&t.closest('button.action.tocart, button[data-role="tocart"], a.action.tocart');if(!b)b=t&&t.closest&&t.closest('form[data-role="tocart-form"] button[type="submit"], form#product_addtocart_form button[type="submit"]');if(!b)return;setTimeout(function(){reloadCart(0);},1200);setTimeout(function(){reloadCart(0);},3000);}catch(e){}},true);` +
      // poza checkout: jeśli brak cart.data_id w LS — dociągnij (też po add-to-cart / nawigacji)
      `if(!isCheckout){setTimeout(function(){try{var raw=localStorage.getItem("mage-cache-storage");var o=raw?JSON.parse(raw):{};if(!o.cart||o.cart.data_id==null){reloadCart(0);}}catch(e){reloadCart(0);}},3500);}` +
      `var xo=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(m,u){` +
      `var origUrl=u;arguments[1]=fix(u);` +
      `if(czyCartAdd(origUrl)){try{this.addEventListener("load",function(){try{if(this.status>=200&&this.status<400){reloadCart(0);}}catch(e){}});}catch(e){}}` +
      `return xo.apply(this,arguments);};` +
      `if(window.fetch){var _f=window.fetch;window.fetch=function(i,init){` +
      `var origFetchUrl=(typeof i==="string")?i:(i&&i.url);` +
      `if(typeof i==="string")i=fix(i);` +
      `else if(i&&typeof i.url==="string")i=new Request(fix(i.url),i);` +
      `var fp=_f.call(this,i,init);` +
      `if(czyCartAdd(origFetchUrl)&&fp&&typeof fp.then==="function"){fp.then(function(r){try{if(r&&r.status>=200&&r.status<400)reloadCart(0);}catch(e){}}).catch(function(){});}` +
      `return fp;};}` +
      `document.addEventListener("click",function(ev){` +
      `var btn=ev.target&&ev.target.closest&&ev.target.closest("[data-role=\\"proceed-to-checkout\\"]");` +
      `if(btn){ev.preventDefault();ev.stopPropagation();location.href=p+"/checkout/";return;}` +
      `var cart=ev.target&&ev.target.closest&&ev.target.closest("a.action.showcart,a.showcart,.minicart-wrapper a.action.viewcart");` +
      `if(cart&&ev.metaKey){return;}` +
      `var a=ev.target&&ev.target.closest&&ev.target.closest("a[href]");` +
      `if(!a)return;var h=a.getAttribute("href")||"";var n=fix(h);if(n!==h)a.setAttribute("href",n);` +
      `},true);` +
      `}catch(e){}})();</script>`;
    out = out.replace(/<head([^>]*)>/i, `<head$1>${boot}`);
  }

  return out;
}

/** Body POST (form) idące do Magento — uenc z powrotem na domenę Magento? Nie:
 *  Magento dekoduje uenc i redirectuje użytkownika. Uenc w requestcie
 *  musi wskazywać proxy public URL. */
function rewriteOutgoingRequestUrl(pathWithQuery) {
  return rewriteUencInText(pathWithQuery);
}

function rewriteOutgoingBody(buf, contentType) {
  if (!buf || !buf.length) return buf;
  const ct = String(contentType || "").toLowerCase();
  if (
    ct.includes("application/x-www-form-urlencoded") ||
    ct.includes("text/") ||
    ct.includes("json") ||
    ct.includes("javascript") ||
    !ct
  ) {
    const text = buf.toString("utf8");
    if (text.indexOf("uenc") < 0 && text.indexOf("sklepfirmowyunilever") < 0) {
      return buf;
    }
    const next = rewriteUencInText(
      text.replace(/https?:\/\/(?:www\.)?sklepfirmowyunilever\.pl/gi, PROXY_PUBLIC_BASE)
    );
    return Buffer.from(next, "utf8");
  }
  return buf;
}

function shouldRewrite(contentType) {
  if (!contentType) return false;
  const ct = contentType.toLowerCase();
  return (
    ct.includes("text/html") ||
    ct.includes("text/css") ||
    ct.includes("javascript") ||
    ct.includes("json") ||
    ct.includes("text/plain") ||
    ct.includes("xml")
  );
}

module.exports = {
  MAGENTO_HOST,
  PROXY_PREFIX,
  PROXY_PUBLIC_ORIGIN,
  PROXY_PUBLIC_BASE,
  magentoOrigin,
  magentoEncodeUrl,
  magentoDecodeUrl,
  toProxyPath,
  toProxyPublicUrl,
  toMagentoSideUrl,
  rewriteLocation,
  rewriteMagentoUrlsInText,
  rewriteBodyText,
  rewriteUencInText,
  rewriteOutgoingRequestUrl,
  rewriteOutgoingBody,
  shouldRewrite,
  isExternalPayHost
};
