# Polityka prywatności — Sklep Unilever (aplikacja mobilna)

**Wersja robocza pod Google Play.** Przed publikacją: wstaw dane administratora, hosting URL (HTTPS, nie PDF) i ewentualną zgodę Unilever na markę.

**Administrator:** [IMIĘ / FIRMA]  
**Kontakt:** [EMAIL]  
**Ostatnia aktualizacja:** 2026-12-03

## 1. Zakres

Aplikacja ułatwia dostęp do sklepu pracowniczego Unilever (konto firmowe). Pobrać może każdy; korzystanie wymaga logowania do sklepu firmowego.

## 2. Jakie dane przetwarzamy

| Dane | Cel | Podstawa |
|---|---|---|
| Adres e-mail służbowy i hasło do sklepu | Autouzupełnianie logowania Magento (tylko na urządzeniu / w sesji) | Wykonanie usługi na żądanie użytkownika |
| Kod SMS logowania | Weryfikacja logowania; opcjonalnie przekazanie sparowanemu urządzeniu rodziny | Zgoda / wykonanie usługi |
| Identyfikatory parowania urządzeń (Firebase) | Połączenie telefonu pracownika z urządzeniem rodziny / PC | Wykonanie usługi |
| Tokeny / sesja Magento (cookies) | Utrzymanie zalogowania w WebView / proxy PC | Wykonanie usługi |
| Dane techniczne Firebase (Auth UID, RTDB) | Parowanie, status, synchronizacja | Wykonanie usługi |
| Wersja aplikacji / diagnostyka aktualizacji | Aktualizacje (build sideload) lub Play | Uzasadniony interes / usługa |

**Nie sprzedajemy danych.** Nie używamy ich do reklamy zewnętrznej.

## 3. Udostępnianie

- **Google Firebase** (Auth, Realtime Database) — infrastruktura parowania i sesji.
- **Sklep Magento (sklepfirmowyunilever.pl)** — logowanie i zakupy zgodnie z regulaminem sklepu.
- **Google Play** — dystrybucja i aktualizacje (wariant Play).

## 4. SMS

- **Wariant Google Play:** brak uprawnień `READ_SMS` / `RECEIVE_SMS`. Kod: ręczne wpisanie lub jednorazowa zgoda (SMS User Consent).
- **Wariant sideload (APK poza Play):** opcjonalny odczyt skrzynki SMS wyłącznie w celu kodu logowania sklepu i ewentualnego relay do sparowanych urządzeń.

## 5. Przechowywanie

Dane logowania i parowania są na urządzeniu (w tym chronione preferencje) oraz w Firebase w zakresie niezbędnym do działania funkcji. Sesje proxy PC mają ograniczony czas życia.

## 6. Prawa użytkownika

Możesz żądać dostępu, poprawienia lub usunięcia danych lokalnych (wyczyść dane aplikacji / odinstaluj) oraz usunięcia powiązań parowania w aplikacji. W sprawach konta sklepowego Unilever — zgodnie z polityką sklepu firmowego.

## 7. Dzieci

Aplikacja nie jest przeznaczona dla osób poniżej 16 lat (sklep pracowniczy).

## 8. Zmiany

Aktualizacje tej polityki publikujemy pod tym samym URL; data „Ostatnia aktualizacja” się zmienia.
