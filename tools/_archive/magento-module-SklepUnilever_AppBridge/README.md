# SklepUnilever_AppBridge

Moduł Magento 2: jednorazowy transfer logowania telefon → PC **bez** rozszerzenia Chrome.

## Endpointy

| Metoda | Ścieżka | Opis |
|--------|---------|------|
| GET/POST | `/sklepunilever-bridge/issue?pcSessionId=` | Mint `ssoUrl` (wymaga zalogowanego customera) |
| GET | `/sklepunilever-bridge/consume?t=` | `loginById` + redirect `/` |

## Instalacja (serwer sklepu)

Skopiuj katalog jako `app/code/SklepUnilever/AppBridge/`, potem:

```bash
bin/magento module:enable SklepUnilever_AppBridge
bin/magento setup:upgrade
bin/magento cache:flush
```

## Test ręczny

1. Zaloguj się w sklepie (telefon/WebView).
2. `GET /sklepunilever-bridge/issue` → JSON z `ssoUrl`.
3. Otwórz `ssoUrl` w **innej** przeglądarce / trybie incognito → powinno zalogować.
4. Ponowne otwarcie tego samego URL → odrzucenie.
