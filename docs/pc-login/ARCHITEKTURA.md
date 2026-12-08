# Logowanie PC — przeglądarka + PIN + proxy

## Flow

1. **Przeglądarka** (`sklepunilever-app.web.app`) tworzy sesję: QR (`#k=`) + kod 8 znaków (~5 min).
2. **Apka** claim → loguje Magento (e-mail/hasło/SMS) w tle.
3. Apka wysyła zaszyfrowane cookies do `pc_sessions/{id}/payload`.
4. Przeglądarka odszyfrowuje → `POST /api/pc-session` → jar proxy.
5. Przeglądarka otwiera `/sklep/enter?t=…` → `/sklep/` (HTML z przepisanych URL Magento).
6. Sesja RTDB → `consumed`; PIN usuwany.

## Role

| Warstwa | Robi |
|---------|------|
| Przeglądarka | PIN/QR, decrypt, bind, zasłona |
| Apka | Claim, Magento, `opublikujCookies` |
| Proxy | `functions/` (`pcApi`/`pcProxy` albo `local-server.js`) |

## Deploy

- **Blaze:** `firebase deploy --only functions,hosting,database`, `PROXY_ORIGIN=""` w `app.js`.
- **Spark (tymczasowo):** `node functions/local-server.js` + cloudflared, ustaw `PROXY_ORIGIN` na URL tunelu.

## Archiwum

`tools/_archive/`, `tools/chrome-extension-pc-login`.
