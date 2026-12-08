# Etap 5 SEC-02 — checklist Firebase Emulator (bez deploy prod)

Źródło reguł: `database.rules.proposed.json`  
Klient: restore/v1.0.24 (claim bez publicznego `waiting_pc` read, SMS TTL 5 min, PC bez `pc_pins`).

## Przygotowanie
- [ ] `firebase emulators:start --only database,auth`
- [ ] Załaduj `database.rules.proposed.json` (nie produkcja)
- [ ] Dwa anon UID: `pc`, `phone` (nadajnik), `family` (odbiorca), `stranger`

## transmitters / receivers
| ID | Test | Oczekiwane |
|----|------|------------|
| E01 | family odczyt całego `transmitters/$uid` | DENY |
| E02 | family odczyt `receivers/$family` | ALLOW |
| E03 | blocked=true → credentials | DENY |
| E04 | blocked=false → credentials | ALLOW |
| E05 | stranger zapis credentials | DENY |
| E06 | phone zapis syncCode własny | ALLOW |

## pairing_codes
| ID | Test | Oczekiwane |
|----|------|------------|
| E07 | stranger nadpisuje cudzy kod | DENY |
| E08 | phone tworzy własny kod | ALLOW |
| E09 | auth odczyt kodu (lookup) | ALLOW (świadomie — krótki TTL po stronie klienta) |

## smsRelay
| ID | Test | Oczekiwane |
|----|------|------------|
| E10 | zapis kodu z ts > 5 min wstecz | DENY |
| E11 | blocked odbiorca odczyt | DENY |
| E12 | approved odbiorca odczyt świeżego | ALLOW |

## pc_sessions / pc_pins
| ID | Test | Oczekiwane |
|----|------|------------|
| E13 | stranger odczyt `waiting_pc` po znanym id | DENY |
| E14 | pc tworzy `waiting_pc` z TTL≤5min | ALLOW |
| E15 | phone claim `waiting_pc`→`claimed` (bez wcześniejszego read) | ALLOW (obecnie: każdy auth ze znanym id — OPEN risk) |
| E15b | stranger claim cudzej sesji po znanym sessionId | DENY (wymaga poprawki reguł — OPEN) |
| E15c | zmiana transmitterUid po claim | DENY (OPEN w proposed) |
| E15d | phone oznaczConsumed | DENY |
| E16 | phone przedłuża `expiresAt` przy claim | DENY |
| E17 | zapis `keyWrap` / `cookies` / `key` | DENY |
| E18 | AES payload tylko przy `ready` + aad=sessionId | ALLOW zgodne / DENY złe |
| E19 | wygasła sesja — claim | DENY |
| E20 | pc: `ready`→`consumed` + null payload | ALLOW |
| E21 | zapis/odczyt `pc_pins` | DENY |
| E22 | PIN nie odzyskuje AES | N/A klient — QR `#k=` only |

## access / login requests
| ID | Test | Oczekiwane |
|----|------|------------|
| E23 | receiver tworzy pending z dobrym syncCode | ALLOW |
| E24 | receiver zmienia status po create | DENY |
| E25 | phone zatwierdza / odrzuca | ALLOW |

## Regresja ręczna (po emulatorze, przed prod)
- [ ] QR PC → telefon claim → Magento → cookies na PC
- [ ] SMS MarketUL `KOD: ######` + rodzina relay
- [ ] FGS start/stop przy odbiorcach / blocked / resume
- [ ] Tryb ograniczony bez SMS

**PROD_DEPLOY: NO** dopóki E01–E25 nie przejdą.
