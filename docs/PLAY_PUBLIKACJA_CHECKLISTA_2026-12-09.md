# Publikacja Play — checklist i treści gotowe do wklejenia (stan 2026-12-09)

> Dokument przygotowany lokalnie. **Nic nie zostało wysłane do Google Play Console.**
> Zweryfikowane buildy: `versionCode 35 / versionName 1.0.34`, `targetSdk 36`, `minSdk 26`.
> Polityka prywatności (HTTPS): https://sklepunilever-app.web.app/privacy.html (zweryfikowano HTTP 200).

## 1. Artefakty

| Plik | Zastosowanie | Podpis |
|---|---|---|
| `app\build\outputs\bundle\playRelease\app-play-release.aab` | Upload do Play Console (track zamknięty → produkcja) | Play Upload (`CN=Sklep Unilever Play Upload`, SHA-256 `cc7f7808…0f9`) |
| `app\build\outputs\apk\play\release\app-play-release.apk` | Kontrola lokalna (`aapt`/instalacja testowa) | Play Upload |
| `app\build\outputs\apk\sideload\release\app-sideload-release.apk` | GitHub Releases + `update.json` | Nowy `cloud-upload.keystore` (`CN=Sklep Unilever Sideload Upload`, SHA-256 `6c6bedef…182358b`) |
| `app\build\outputs\mapping\playRelease\mapping.txt` | **Zachować** (Crashlytics) | — |
| `app\build\outputs\mapping\sideloadRelease\mapping.txt` | **Zachować** (Crashlytics) | — |

Buildy po poprawce R8 (`WorkDatabase_Impl`/`NowosciWorker` keep) zielone: `assemblePlayDebug`,
`assembleSideloadDebug`, `assemblePlayRelease`, `assembleSideloadRelease`, `bundlePlayRelease`;
`lintVital` obu release przechodzi. Higiena `aapt` Play release potwierdzona (brak SMS/install/battery/FGS-special).

## 2. Data Safety — odpowiedzi do Play Console (App content → Data safety)

Formularz pyta m.in.: czy zbierasz/udostępniasz dane, typy danych, cel, szyfrowanie w transporcie,
możliwość żądania usunięcia, przegląd niezależny. Poniżej proponowane odpowiedzi **dla wariantu Play**
(wariant sideload nie trafia do Play Console).

### Czy aplikacja zbiera lub udostępnia dane użytkowników? **Tak**

| Typ danych (Play) | Zbierane | Udostępniane | Cel | Uwagi |
|---|---|---|---|---|
| Adres e-mail | Tak — email konta sklepu wpisywany przez użytkownika | Tak — wyłącznie do Magento (`sklepfirmowyunilever.pl`) przy logowaniu | Funkcjonalność aplikacji | Na urządzeniu w szyfrowanych preferencjach |
| Inne dane osobowe (hasło) | Tak — hasło do sklepu wpisywane przez użytkownika | Tak — wyłącznie do Magento przy logowaniu | Funkcjonalność aplikacji | Nigdy jawnie w RTDB (wyłącznie ciphertext AES-256-GCM przy publikacji do sparowanych urządzeń) |
| Wiadomości (SMS/MMS) | Tak — **tylko kod logowania** (Play: SMS User Consent albo wpis ręczny). **Brak `READ_SMS`/`RECEIVE_SMS`** w manifeście Play | Nie (w Play kod nie jest przekazywany do RTDB relay) | Funkcjonalność aplikacji | W sideload skrzynka SMS jest odrębną, opcjonalną funkcją poza Play |
| Identyfikatory urządzenia / inne ID | Tak — Firebase Auth UID (anonimowy), ID parowania, **token FCM jako identyfikator urządzenia** | Tak — Google Firebase (Auth/RTDB/FCM) | Funkcjonalność aplikacji | Token FCM: `transmitters/$uid/fcmToken` albo `receiver_sessions/$uid/fcmToken`; reguły: tylko właściciel, string 21–511 znaków |
| Aktywność w aplikacji | Tak — status parowania (`accessRequests`/`loginRequests`), status logowania PC, snapshot Nowości, koszyk lokalny | Tak — Firebase (parowanie/status) | Funkcjonalność aplikacji | Koszyk: lokalnie na urządzeniu; zakupy finalizowane w WebView Magento |
| Dane finansowe | Nie zbierane natywnie przez aplikację | — | — | Płatność (PayU/karty) odbywa się wyłącznie w WebView sklepu Magento — nie logujemy danych kart |

### Bezpieczeństwo i usuwanie (deklaracje formularza)

- **Szyfrowane w transporcie:** Tak (HTTPS/TLS; RTDB/Firebase i Magento po HTTPS).
- **Możliwość żądania usunięcia danych:** Tak.
  - W aplikacji: Ustawienia → „Usuń moje dane” (`UsuwanieDanych.usunWszystko`) — usuwa konto Firebase, powiązane węzły RTDB (w tym `fcmToken`), zapisane dane logowania, koszyki, cache i dane WebView; po usunięciu restart pokazuje czysty onboarding.
  - URL do żądania usunięcia dla Play Console: https://sklepunilever-app.web.app/privacy.html (uzupełnić o jawny adres e-mail administratora przed produkcją).
- **Sprzedaż/udostępnianie reklamodawcom ani podmiotom trzecim:** Nie. Dane trafiają wyłącznie do: Google Firebase (Auth/RTDB/FCM), sklepu Magento użytkownika po jego zalogowaniu oraz Google Play (dystrybucja).
- **Przegląd niezależny (audyt zewnętrzny):** Nie dotyczy / brak.

### Uprawnienia w manifeście Play (do sekcji „Uprawnienia” w Consoli)

Obecne (zweryfikowane `aapt dump permissions` na `app-play-release.apk`):
`INTERNET`, `POST_NOTIFICATIONS`, `ACCESS_NETWORK_STATE`, `WAKE_LOCK`,
`com.google.android.c2dm.permission.RECEIVE`, `RECEIVE_BOOT_COMPLETED`, `FOREGROUND_SERVICE`.
**Brak:** `READ_SMS`, `RECEIVE_SMS`, `REQUEST_INSTALL_PACKAGES`,
`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `FOREGROUND_SERVICE_SPECIAL_USE`.

## 3. Closed testing — opis dla testerów (App content / track zamknięty)

> **Sklep fabryczny — testy zamknięte**
>
> Aplikacja pomocnicza do sklepu pracowniczego. Pobrać może każdy, ale zakupy/logowanie działają tylko z aktywnym kontem w sklepie firmowym.
>
> Do testów zapraszamy pracowników/rodzinę/znajomych osoby rozwijającej aplikację. Tester powinien mieć konto w sklepie firmowym albo korzystać wyłącznie z funkcji gościa (parowanie urządzeń, powiadomienia, lista Nowości po pierwszej synchronizacji).
>
> Co sprawdzić:
> 1. Uruchomienie i onboarding (rola Pracownik/Rodzina).
> 2. Ekran główny i sekcja Nowości (po pierwszej synchronizacji; na czystej instalacji bez danych „Brak produktów” jest oczekiwane).
> 3. WebView sklepu (https://sklepfirmowyunilever.pl) — wymaga zalogowania danymi służbowymi testera.
> 4. Powiadomienia o prośbach parowania/logowania (przyznaj uprawnienie Powiadomienia).
>
> Aplikacja nie jest oficjalnym produktem Unilever. Aktualizacje w tym tracku dostarcza Google Play.

Osoby testujące (lista adresów e-mail kont Google): `[UZUPEŁNIJ listę testerów]`.

## 4. Polityka prywatności

- URL w Consoli: https://sklepunilever-app.web.app/privacy.html
- Źródło hostingu: `docs\pc-login\privacy.html` (Firebase Hosting, `public: docs/pc-login`).
- Wersja robocza MD: `docs\PRIVACY_POLICY_PL.md`.
- **Przed produkcją uzupełnić:** dane administratora (imię/firma), jawny e-mail kontaktowy oraz dopisać wprost: Firebase Auth UID, token FCM, dane parowania/koszyka, cel (funkcjonalność aplikacji), szyfrowanie w transporcie, brak sprzedaży/udostępniania reklamodawcom oraz ścieżkę usunięcia (w aplikacji + adres URL/e-mail do żądania usunięcia). Obecna wersja HTML jest krótsza od MD.

## 5. Lista do akceptacji — sprzątanie logów na rootcie projektu

**Nie usunięto żadnego pliku.** Do decyzji: kasować pliki `*.log`/`*.err` z roota projektu (66 plików, ok. 0,4 MB). Pełna lista (nazwy):

`build_aab.log`, `build_aab_v26.log`, `build_audit.log`, `build_audit_images.log`, `build_output.log`, `build_play_release_v34.log`, `build_play_release_v34_bez_napisu.log`, `build_play_tests.log`, `build_release_v34.log`, `build_sideload_debug_v34.log`, `build_test_v33.log`, `build_tests.log`, `build_v27.err.log`, `build_v27.log`, `build_v27_success.log`, `build_v28.err.log`, `build_v28.log`, `build_v29.err.log`, `build_v29.log`, `build_v29_success.log`, `build_v30.log`, `build_v30b.log`, `build_v31.log`, `build_v32.log`, `build_v32b.log`, `build_v32c.log`, `build_v32d.log`, `build_v32e.log`, `build_v32f.log`, `build_v33.err.log`, `build_v33.log`, `build_v33_audit.err.log`, `build_v33_audit.log`, `build_v33b.err.log`, `build_v33b.log`, `build-fix-debug.err`, `build-fix-debug.log`, `build-fix-debug2.err`, `build-fix-debug2.log`, `build-fix-debug3.err`, `build-fix-debug3.log`, `build-fix-play.err`, `build-fix-play.log`, `build-fix-release.err`, `build-fix-release.log`, `build-fix-release2.err`, `build-fix-release2.log`, `build-fix-release3.err`, `build-fix-release3.log`, `build-release.err`, `build-release.log`, `build-verify.err`, `build-verify.log`, `deploy_auditfix.log`, `deploy_firebase.err.log`, `deploy_firebase.log`, `deploy_fix.log`, `deploy_fix2.log`, `deploy_functions_v31.log`, `deploy_functions_v32_20261209-115248.log`, `deploy_payreturn.log`, `deploy-fix.err`, `deploy-fix.log`, `deploy-fix2.log`, `firebase_deploy_v34.log`, `install_sideload.log`.

**Nigdy nie kasować:** `AUDYT_FUNKCJI_2026-12-09.md`, `app\build\outputs\mapping\` (Crashlytics), `update.json`, `database.rules.json`, `keystore\`.

## 6. GitHub / sideload (osobna ścieżka, bez wpływu na Play)

- Sideload release jest teraz podpisany **nowym** `keystore\cloud-upload.keystore` (alias `androiddebugkey`, hasła w `local.properties` + kopia w `keystore\cloud-upload.pass.txt`).
- Konsekwencja: istniejące instalacje sideload ze starym podpisem (np. debug `b3b3d94b…`) wymagają odinstalowania przed instalacją nowego APK — zaakceptowano świadomie (Opcja 3).
- `update.json` na GitHubie musi wskazywać APK podpisany tym samym nowym kluczem; `AktualizacjaAplikacji.weryfikujPodpisApk` odrzuci APK z innym certyfikatem.
- **Bez Twojej zgody:** brak commita, pusha i publikacji GitHub Release.

## 7. Pozostałe ryzyka / ręczne akcje

1. **Play Console (ręcznie):** upload AAB na track wewnętrzny → pełny test Flexible In-App Update (poza Play zwraca błąd PlayCore — lokalnie zweryfikowano tylko brak crasha/spamu).
2. **Kopia zapasowa kluczy (pilne):** skopiuj `keystore\cloud-upload.keystore` + `keystore\cloud-upload.pass.txt` (oraz play) poza repozytorium; utrata = utrata ciągłości aktualizacji.
3. **Testerzy closed track:** uzupełnij listę e-maili i dodaj ich w Consoli.
4. **Polityka prywatności:** uzupełnij administratora/e-mail/klauzule FCM+UID+koszyk+usunięcie; po edycji `docs\pc-login\privacy.html` wykonaj deploy Hostingu.
5. **WebView z prawdziwym loginem:** test na urządzeniu wymaga danych służbowych testera (na czystej instalacji aplikacja celowo nie wpuszcza do sklepu bez danych).
6. **Usuwanie danych:** testować wyłącznie na koncie jednorazowym/gościu; na prawdziwym koncie nie wykonywać bez zgody.
