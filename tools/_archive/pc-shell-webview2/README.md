# Sklep Unilever PC (WebView2 Shell) — F4

Mała aplikacja Windows, która **automatycznie wstawia sesję Magento** (cookies HttpOnly) po sparowaniu z telefonem.

Wzór: WhatsApp Desktop / password managers — **własny klient**, nie rozszerzenie Chrome i nie kod Magento.

## Wymagania

- Windows 10/11
- [WebView2 Runtime](https://developer.microsoft.com/microsoft-edge/webview2/) (Evergreen — zwykle już zainstalowany z Edge)
- Telefon z apką Sklep Unilever (logowanie + publikacja cookies)

## Uruchomienie (gotowy build)

```text
tools/pc-shell-webview2/dist/win-x64/SklepUnileverPc.exe
```

Albo skrypt:

```powershell
powershell -NoProfile -File .\Start-SklepPc.ps1
```

1. Na PC uruchom `SklepUnileverPc.exe` — pojawi się QR + kod 8 znaków.
2. Na telefonie: **PC → skanuj QR** (lub wpisz kod).
3. Telefon loguje się do Magento (e-mail / hasło / SMS) i publikuje zaszyfrowane cookies.
4. Shell odszyfrowuje, ustawia cookies w WebView2 (`HttpOnly=true`) i otwiera sklep — **zalogowany**.

## Build od zera

```powershell
# SDK 8 (jeśli brak): https://dot.net/v1/dotnet-install.ps1
$env:PATH = "$env:USERPROFILE\dotnet-sdk-8;$env:PATH"
cd tools\pc-shell-webview2
dotnet publish -c Release -r win-x64 --self-contained true `
  -p:PublishSingleFile=true `
  -p:IncludeNativeLibrariesForSelfExtract=true `
  -o .\dist\win-x64
```

## Bezpieczeństwo

- Klucz AES tylko w QR `#k=` / wrap kodu — nie w RTDB plain.
- Payload TTL 5 min; po Apply: `status=consumed`, `payload=null`.
- Wartości cookies **nie są logowane**.
- Profil WebView2: `%LocalAppData%\SklepUnileverPc\WebView2`.

## Pliki

| Plik | Rola |
|------|------|
| `MainForm.cs` | UI + QR + sesja |
| `CryptoPc.cs` | AES-GCM / PBKDF2 (jak `app.js`) |
| `FirebaseClient.cs` | Auth anonymous + RTDB REST |
| `CookieApplier.cs` | F4 HttpOnly → WebView2 |
