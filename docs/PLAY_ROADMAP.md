# Roadmapa publikacji Play

## Zrobione w kodzie

- [x] Flavor `play` / `sideload`
- [x] Play: bez `READ_SMS`, `RECEIVE_SMS`, `REQUEST_INSTALL_PACKAGES`
- [x] Play: SMS User Consent + ręczne wpisanie
- [x] Play: wyłączony self-update z GitHub
- [x] Szkic polityki prywatności i Data Safety

## Zostało przed Production

1. Hostować `PRIVACY_POLICY_PL.md` pod HTTPS i wkleić URL w Consoli + link w apce.
2. Play App Signing — nowy **upload keystore** (nie `androiddebugkey` / hasło `android`).
3. Decyzja marki: zgoda Unilever **albo** neutralna nazwa listingu.
4. Closed testing → screenshots, content rating, deklaracja FGS.
5. (Opcja) Play In-App Updates zamiast GitHub na `play`.
6. Relay SMS → rodzina w tle na Play jest ograniczony (brak skrzynki); sideload bez zmian.

## Komendy

```bash
./gradlew :app:bundlePlayRelease
./gradlew :app:assembleSideloadRelease
```
