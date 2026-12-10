# Google Play — Data Safety (szkic deklaracji)

Uzupełnij w Play Console → App content → Data safety. Trzymaj zgodność z `PRIVACY_POLICY_PL.md`.

## Czy aplikacja zbiera dane? **Tak**

## Dane zbierane / udostępniane

| Kategoria Play | Przykład w apce | Zebrane | Udostępnione | Cel |
|---|---|---|---|---|
| Dane osobowe — e-mail | Email konta Magento | Tak (na urządzeniu / sesja) | Tak → Magento | Funkcjonalność aplikacji |
| Dane osobowe — hasło | Hasło Magento | Tak (lokalnie, chronione) | Tak → Magento (logowanie) | Funkcjonalność |
| Wiadomości — SMS / MMS | Kod OTP (Play: Consent / ręcznie / po włączeniu dostępu do powiadomień i kliknięciu pracownika; sideload: skrzynka) | Tak (tylko kod) | Tak, wyłącznie jako ciphertext AES-256-GCM → Firebase (rodzina), tylko po decyzji pracownika | Funkcjonalność |
| Identyfikatory urządzenia / inne | Firebase Auth UID, ID parowania | Tak | Tak → Firebase | Funkcjonalność |
| Aktywność w aplikacji | Status logowania PC / parowania | Tak | Tak → Firebase | Funkcjonalność |

## Bezpieczeństwo

- Dane w tranzycie szyfrowane (HTTPS).
- Możliwość żądania usunięcia: wyczyść dane aplikacji + usuń parowanie; konto sklepu = Unilever.

## Nie dotyczy (zazwyczaj)

- Lokalizacja, kontakty, zdjęcia, mikrofon, zdrowie, finanse bankowe (poza płatnością w sklepie Magento/PayU w WebView — opisz jako dane przetwarzane przez sklep, nie przez apkę natywnie, jeśli nie logujecie ich u siebie).

## Uprawnienia wrażliwe w manifeście **play**

- Brak `READ_SMS` / `RECEIVE_SMS`
- Brak `REQUEST_INSTALL_PACKAGES`
- Pozostaje m.in. `INTERNET`, `POST_NOTIFICATIONS`, FGS `specialUse` (deklaracja w Consoli — po Play OTP relay w tle jest ograniczony)

## Build

```text
./gradlew :app:bundlePlayRelease
./gradlew :app:assembleSideloadRelease   # GitHub / poza Play
```
