"use strict";

/** Smoke: zapisuje jar Admin SDK → enter → /sklep/ przez Hosting. */
const crypto = require("crypto");
const admin = require("firebase-admin");
const { execFileSync } = require("child_process");
const fs = require("fs");
const os = require("os");
const path = require("path");

admin.initializeApp({
  databaseURL:
    "https://sklepunilever-app-default-rtdb.europe-west1.firebasedatabase.app"
});
const { getDatabase } = require("firebase-admin/database");

const HMAC = process.env.PC_PROXY_HMAC_SECRET || "";
if (!HMAC || HMAC.length < 32) {
  console.error("Ustaw PC_PROXY_HMAC_SECRET (min. 32 znaki) przed smoke-e2e.");
  process.exit(1);
}
const HOST = "https://sklepunilever-app.web.app";

function signSid(sid) {
  const mac = crypto.createHmac("sha256", HMAC).update(sid).digest("base64url");
  return `${sid}.${mac}`;
}

(async () => {
  const sid = crypto.randomBytes(16).toString("hex");
  const token = signSid(sid);
  const expiresAt = Date.now() + 60 * 60 * 1000;
  await getDatabase().ref(`pc_proxy_jars/${sid}`).set({
    cookies: "",
    expiresAt,
    sessionId: "smoke-e2e",
    updatedAt: Date.now()
  });
  console.log("jar_ok", sid);

  const jarFile = path.join(os.tmpdir(), `pc-smoke-${sid}.txt`);
  const htmlFile = path.join(os.tmpdir(), `pc-smoke-${sid}.html`);
  const enter = `${HOST}/sklep/enter?t=${encodeURIComponent(token)}`;

  const headers = execFileSync(
    "curl.exe",
    ["-sI", enter],
    { encoding: "utf8" }
  );
  console.log("--- enter headers ---");
  console.log(headers.split("\n").slice(0, 12).join("\n"));
  if (!/set-cookie:\s*__session=/i.test(headers)) {
    console.error("FAIL: no __session Set-Cookie on enter");
    process.exit(2);
  }

  execFileSync(
    "curl.exe",
    [
      "-sL",
      "-c",
      jarFile,
      "-b",
      jarFile,
      enter,
      "-o",
      htmlFile,
      "-w",
      "final=%{http_code} size=%{size_download}\n"
    ],
    { encoding: "utf8", stdio: ["ignore", "inherit", "inherit"] }
  );

  // Kontrola sekcji koszyka przez proxy (powinna wymagać sesji, nie 500).
  const sectionOut = execFileSync(
    "curl.exe",
    ["-s", "-o", "-", "-w", "\n%{http_code}", "-b", jarFile, `${HOST}/sklep/customer/section/load/`],
    { encoding: "utf8" }
  );
  console.log("section-load:", sectionOut.split("\n").slice(-2).join(" "));
  if (/pcProxy|Proxy error/i.test(sectionOut) && !/401|403/.test(sectionOut)) {
    console.error("FAIL: section/load przez proxy zwrócił błąd serwera");
    process.exit(5);
  }

  const html = fs.readFileSync(htmlFile, "utf8");
  if (html.includes("Brak sesji proxy")) {
    console.error("FAIL: still no session after enter");
    process.exit(3);
  }
  if (!html.includes("/sklep/")) {
    console.error("FAIL: missing /sklep/ rewrite in HTML");
    process.exit(4);
  }
  console.log("PASS: enter+__session+/sklep rewrite");
  await getDatabase().ref(`pc_proxy_jars/${sid}`).remove();
  process.exit(0);
})().catch((e) => {
  console.error(e);
  process.exit(1);
});
