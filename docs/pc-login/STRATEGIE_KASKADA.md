# Logowanie PC — proxy Magento (ścieżka 2)

## Happy path

1. PC: QR + kod (TTL), zasłona po claim.
2. Telefon: skan/kod → Magento e-mail/hasło/SMS **w ukrytym WebView**.
3. Telefon publikuje AES cookies → PC odszyfrowuje.
4. PC: `POST /api/pc-session` (+ Firebase idToken) → serwer trzyma jar Magento.
5. PC: `/sklep/enter?t=…` → HttpOnly `pc_proxy` → `/sklep/` (reverse proxy z cookies).
6. Użytkownik widzi **już zalogowany** sklep — bez gołego `sklepfirmowyunilever.pl`.

Awaryjnie: **Zaloguj się za pomocą konta służbowego** → Azure.

## Backend

| Środowisko | Gdzie działa proxy |
|------------|-------------------|
| **Produkt (Blaze)** | Firebase Functions `pcApi` + `pcProxy`, jar w `pc_proxy_jars` (tylko Admin SDK), same-origin na `web.app` |
| **Spark / demo** | `functions/local-server.js` + cloudflared; `PROXY_ORIGIN` w `app.js` |

Włącz Blaze: https://console.firebase.google.com/project/sklepunilever-app/usage/details  
Potem: `firebase deploy --only functions,hosting` i ustaw `PROXY_ORIGIN = ""`.

## Constraint

Zero instalacji na PC. Sesja Magento żyje **po stronie proxy**, nie jako HttpOnly w karcie sklepu.

Proxy przepisuje `uenc` Magento oraz Location (PayU zostaje zewnętrzne; powrót na `web.app/sklep`).
MVP: home / katalog / koszyk / checkout; bramka PayU w nowej karcie/redirect poza `/sklep`, powrót przez przepisany continueUrl.
