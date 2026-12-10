# Polityka prywatności — Sklep Unilever (aplikacja mobilna)

> Wersja robocza treści wystawianej pod: https://sklepunilever-app.web.app/privacy.html
> Źródło publikacji: `docs\pc-login\privacy.html` (Firebase Hosting).

**Administrator:** Dominik Czerwiński  
**Kontakt:** przez stronę aplikacji / GitHub NiewidzialnySI  
**[UZUPEŁNIJ przed produkcją: jawny adres e-mail administratora — nie ma go w repo i nie wolno go zgadywać.]**  
**Ostatnia aktualizacja:** 2026-12-10

## 1. Zakres

Aplikacja ułatwia dostęp do sklepu pracowniczego (konto firmowe). Pobrać może każdy; korzystanie z funkcji sklepu wymaga zalogowania do sklepu firmowego danymi podanymi przez użytkownika. Aplikacja nie jest oficjalnym produktem pracodawcy.

## 2. Jakie dane przetwarzamy i w jakim celu

Przetwarzamy wyłącznie dane potrzebne do działania aplikacji (**cel: funkcjonalność aplikacji**). Nie sprzedajemy danych ani nie udostępniamy ich reklamodawcom lub podmiotom trzecim w celach marketingowych.

| Dane | Cel i zakres | Podstawa |
|---|---|---|
| E-mail służbowy i hasło do sklepu | Logowanie do sklepu Magento. Dane są przechowywane na urządzeniu w chronionych (szyfrowanych) preferencjach. Przy parowaniu na urządzenie rodziny trafia wyłącznie zaszyfrowany pakiet (AES-256-GCM), nigdy hasło jawnie. | Wykonanie usługi na żądanie użytkownika |
| Kod SMS logowania | Weryfikacja logowania w sklepie. Play: ręcznie / SMS User Consent, albo — po włączeniu przez pracownika dostępu do powiadomień aplikacji Wiadomości — wykryty lokalnie i przekazany do sparowanego urządzenia rodziny WYŁĄCZNIE po kliknięciu pracownika (tylko jako zaszyfrowany pakiet AES-256-GCM). Sideload: po zgodzie odczyt kodu; krótkotrwały kod może trafić do sparowanego urządzenia rodziny wyłącznie w celu dokończenia logowania. | Zgoda / wykonanie usługi |
| Anonimowy UID Firebase i identyfikatory parowania | Anonimowe konto Firebase Auth oraz dane techniczne parowania (kod parowania, statusy próśb, nazwy urządzeń podawane przez użytkownika) — połączenie telefonu pracownika z urządzeniem rodziny / sesją PC. | Wykonanie usługi |
| Token FCM | Identyfikator urządzenia wyłącznie do powiadomień o prośbach o dostęp/logowanie. Zapis w RTDB pod kontem użytkownika (`transmitters/$uid/fcmToken`, odbiorca: `receiver_sessions/$uid/fcmToken`), dostęp tylko dla właściciela. | Wykonanie usługi |
| Dane koszyka zapisane przez użytkownika | Pozycje koszyka eksportowane ze sklepu w WebView zapisywane lokalnie (`sklep_koszyki`). Finalizacja zakupów/płatności w Magento / u operatora płatności — aplikacja nie przechowuje danych kart. | Wykonanie usługi |
| Sesja Magento (cookies) i sesja logowania PC | Utrzymanie zalogowania w WebView oraz bezpieczne przekazanie sesji do przeglądarki PC (QR/PIN). Cookies szyfrowane przed zapisem; sesja PC krótkotrwała. | Wykonanie usługi |
| Diagnostyka Firebase Crashlytics | Raportowanie awarii (logi błędów, dane techniczne urządzenia) w celu naprawy błędów. | Uzasadniony interes / usługa |
| Snapshot Nowości i status synchronizacji | Lista nowości ze sklepu na urządzeniu pracownika i sparowanych urządzeniach oraz status synchronizacji. | Wykonanie usługi |

## 3. Udostępnianie danych

Dane trafiają wyłącznie do podmiotów potrzebnych do działania aplikacji:

- **Google Firebase** (Auth, Realtime Database, Cloud Messaging, Crashlytics) — parowanie, powiadomienia, statusy i diagnostyka.
- **Sklep Magento (sklepfirmowyunilever.pl)** — logowanie i zakupy zgodnie z regulaminem sklepu, po zalogowaniu danymi użytkownika.
- **Google Play** — dystrybucja i aktualizacje w wariancie Play. W wariancie APK poza Play aktualizacje pobierane są z GitHub Releases.

**Nie sprzedajemy danych.** Nie używamy ich do reklamy zewnętrznej ani nie udostępniamy ich reklamodawcom.

## 4. Uprawnienia i SMS

- **Wariant Google Play:** brak uprawnień `READ_SMS`, `RECEIVE_SMS`, `REQUEST_INSTALL_PACKAGES`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` i `FOREGROUND_SERVICE_SPECIAL_USE`. Kod logowania: ręcznie, jednorazowa zgoda użytkownika (SMS User Consent) albo — po osobnym włączeniu przez pracownika dostępu do powiadomień aplikacji Wiadomości w ustawieniach systemowych — wykrycie lokalnie i przekazanie wyłącznie po jego decyzji osobnym przyciskiem (bez automatycznej wysyłki). Powiadomienia wymagają `POST_NOTIFICATIONS`.
- **Wariant sideload (APK poza Play):** po udzieleniu zgody aplikacja może odczytywać kod logowania z SMS, instalować aktualizacje pobrane w aplikacji, działać w tle oraz korzystać z przyspieszonego budzenia urządzenia. Bez zgód sklep działa w trybie ograniczonym: kod ręcznie, bez relay do rodziny.

## 5. Przechowywanie i bezpieczeństwo

Dane logowania i parowania są na urządzeniu (m.in. chronione preferencje) oraz w Firebase w zakresie niezbędnym do działania funkcji. Transmisja po HTTPS/TLS (szyfrowanie w transporcie). Dane wrażliwe do sparowanych urządzeń / sesji PC są szyfrowane przed zapisem. Sesje PC wygasają po krótkim czasie. Kopia zapasowa Androida wyłączona dla danych aplikacji (`allowBackup=false`).

## 6. Prawa użytkownika i usuwanie danych

- **W aplikacji:** Ustawienia → „Usuń moje dane” (`UsuwanieDanych.usunWszystko`) — usuwa konto Firebase, token FCM, węzły parowania, zapisane dane logowania, koszyki, cache Nowości oraz dane WebView (cookies), wylogowuje użytkownika; restart pokazuje czysty onboarding.
- **Żądanie spoza aplikacji:** użytkownik może zwrócić się do administratora o usunięcie danych urządzenia/konta Firebase — kontakt: strona aplikacji / GitHub NiewidzialnySI. Administrator usunie dane Firebase wskazanego konta parowania, o ile możliwe będzie jego jednoznaczne wskazanie.
- Usunięcie danych aplikacji / odinstalowanie usuwa dane lokalne. Sprawy konta sklepowego (Magento) rozpatruje sklep firmowy zgodnie ze swoim regulaminem.

## 7. Dzieci

Aplikacja nie jest przeznaczona dla osób poniżej 16. roku życia (sklep pracowniczy).

## 8. Zmiany polityki

Aktualizacje publikujemy pod tym samym URL; data „Ostatnia aktualizacja” ulega zmianie.
