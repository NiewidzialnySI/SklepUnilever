# Analiza logowania sklepfirmowyunilever.pl (live scan)

Data skanu: strona produkcyjna w przeglądarce agenta.

## Bramka `/access`

Trzy metody:

| Link | URL | Co to jest |
|------|-----|------------|
| Autologowanie | `/azure/azure/authorize/` | Azure AD Unilever (SSO domenowe) |
| Kod SMS | `/access-email` | e-mail służbowy → token SMS |
| Karta pracownicza | `/access-code` | kod z karty |

## Ścieżka SMS (ta, którą robi apka)

```
/access
  → /access-email
  → POST /accesspage/access/email  (access_email + g-recaptcha-response)
  → (SMS MarketUL: KOD: ######)
  → /validate-token-sms
  → /customer/account/login?access-email=…
  → hasło Magento (login[username] / login[password] + form_key)
  → sklep zalogowany (sesja PHP/Magento, cookies HttpOnly)
```

Tekst na `/access-email`: token po wpisaniu ważny **24h**.

### Formularz e-mail (istotne pola)

- Form: `#access_email_form`
- Action: `POST /accesspage/access/email`
- Pola: `access_email` (required), `g-recaptcha-response`, `am-gdpr-checkboxes-from=ap_email`
- **reCAPTCHA v2 invisible** (sitekey w iframe: `6LfHz4Us…`)
- Dodatkowo na stronie: Magento `#login-form` (username/password) + `form_key` w cookie/JS

### Co widać w `document.cookie` (bez HttpOnly)

`form_key`, `mage-cache-*`, GA, `amcookie_policy_restriction` — **bez** sesji klienta (PHPSESSID / customer — typowo HttpOnly, niewidoczne dla JS).

## Co jest potrzebne do „zalogowania od zera” w przeglądarce PC

1. E-mail służbowy  
2. Rozwiązanie **reCAPTCHA** (invisible)  
3. Kod SMS (apka już umie)  
4. Hasło konta Magento  
5. `form_key` z sesji gościa  
6. Potem przeglądarka sama dostaje **Set-Cookie** od Magento  

To **nie wymaga** kopiowania cookies — wymaga **powtórzenia logowania** na PC (albo SSO Azure).

## Wnioski pod transfer sesji

| Pomysł | Realne? |
|--------|---------|
| Skopiować cookies z telefonu → wstawić w Chrome bez rozszerzenia | **Nie** (HttpOnly + inna domena) |
| Na PC powtórzyć flow e-mail→SMS→hasło; SMS z Firebase | **Tak**, ale reCAPTCHA na PC jest problemem |
| Na PC służbowym Unilever: **Autologowanie Azure** | **Tak** — bez telefonu, jeśli użytkownik w domenie |
| Endpoint Magento „loginById + token” | Tak, ale trzeba Sellpoint/Unilever |

## Rekomendacje produktowe

Kaskada A→B→C: [STRATEGIE_KASKADA.md](./STRATEGIE_KASKADA.md).

1. **A** rozszerzenie + cookies z telefonu (najcichsze).  
2. **B** Azure Autologowanie na PC firmowym.  
3. **C** sklep ręcznie (SMS w apce).  
4. **Nie:** hasło w Firebase, ukryty iframe logowania „w tle”.
