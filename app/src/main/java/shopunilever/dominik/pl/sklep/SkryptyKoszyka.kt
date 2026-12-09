package shopunilever.dominik.pl.sklep

object SkryptyKoszyka {

    const val EKSPORT = """
(function() {
    function tekst(el) {
        return ((el && (el.textContent || el.innerText)) || '').replace(/\s+/g, ' ').trim();
    }
    function licznikMini() {
        var el = document.querySelector('.minicart-wrapper .counter-number, [data-block="minicart"] .counter-number, .counter.qty .counter-number, .counter-number');
        if (!el) return -1;
        var cyfry = tekst(el).replace(/[^\d]/g, '');
        if (!cyfry) return -1;
        var n = parseInt(cyfry, 10);
        return isNaN(n) ? -1 : n;
    }
    function zbierzPozycje() {
        var pozycje = [];
        var selektory = [
            '.cart.item',
            '#shopping-cart-table tbody tr',
            '#shopping-cart-table tr',
            '.minicart-items .product-item',
            '.minicart-items-wrapper .product-item',
            '.block-minicart .product-item'
        ];
        var nodes = [];
        for (var s = 0; s < selektory.length; s++) {
            var found = document.querySelectorAll(selektory[s]);
            if (found && found.length) { nodes = found; break; }
        }
        for (var i = 0; i < nodes.length; i++) {
            var n = nodes[i];
            var a = n.querySelector('a.product-item-photo, a.product-item-link, strong.product-item-name a, .product-item-name a, td.col.item a');
            var nazwa = tekst(n.querySelector('.product-item-name, strong.product-item-name, .product.name a, .col.item .product-item-name')) ||
                tekst(a) || ('Produkt ' + (i + 1));
            var qtyEl = n.querySelector('input.qty, input[data-role="cart-item-qty"], .item-qty, select.qty');
            var ilosc = 1;
            if (qtyEl) {
                var v = qtyEl.value || tekst(qtyEl);
                var parsed = parseInt(v, 10);
                if (!isNaN(parsed) && parsed > 0) ilosc = parsed;
            }
            var cena = tekst(n.querySelector('.price, .minicart-price, .col.price .price, [data-th="Price"] .price'));
            var sku = (n.getAttribute('data-product-sku') || n.getAttribute('data-cart-item-id') || '');
            var url = a && a.href ? a.href : '';
            if (nazwa) pozycje.push({ nazwa: nazwa, sku: sku, ilosc: ilosc, url: url, cena: cena });
        }
        return pozycje;
    }
    var wyslane = false;
    function wyslij(pozycje, info) {
        if (wyslane) return;
        wyslane = true;
        if (window.SklepikPost) {
            window.SklepikPost({ type: 'KOSZYK_EXPORT', pozycje: pozycje, czyPusty: pozycje.length === 0, info: info || '', url: location.href, licznik: licznikMini() });
        }
    }
    var naKoszyku = location.href.indexOf('/checkout/cart') >= 0;
    if (naKoszyku) {
        var od razu = zbierzPozycje();
        if (od razu.length) { wyslij(od razu, 'STRONA_KOSZYKA'); return true; }
        var probyK = 0;
        var timerK = setInterval(function() {
            probyK++;
            var p = zbierzPozycje();
            if (p.length) { clearInterval(timerK); wyslij(p, 'STRONA_KOSZYKA'); }
            else if (probyK >= 9) { clearInterval(timerK); wyslij([], 'PUSTY_KOSZYK'); }
        }, 350);
        return true;
    }
    var mini = document.querySelector('[data-block="minicart"] a.showcart, .minicart-wrapper a.action.showcart, a.action.showcart');
    if (mini) try { mini.click(); } catch (e) {}
    var start = Date.now();
    var stabilnyOd = 0;
    var ostatniLicznik = -1;
    var timer = setInterval(function() {
        var p = zbierzPozycje();
        var l = licznikMini();
        if (p.length) {
            if (!stabilnyOd) stabilnyOd = Date.now();
            ostatniLicznik = l;
            if (Date.now() - stabilnyOd >= 650) { clearInterval(timer); wyslij(p, 'MINICART'); }
            return;
        }
        stabilnyOd = 0;
        if (Date.now() - start > 4500) {
            clearInterval(timer);
            wyslij([], ostatniLicznik > 0 ? 'MINICART_NIE_WYRENDEROWANY' : 'PUSTY_KOSZYK');
        }
    }, 300);
    true;
})();
"""

    /**
     * Wymuszone odświeżenie sekcji cart w Magento (customer-data).
     * Bez tego minicart pokazuje stary licznik z mage-cache-storage.
     */
    const val ODŚWIEŻ_SEKCJĘ_KOSZYKA = """
(function() {
    function mageReady() {
        try { return !!(window.require && require.s && require.s.contexts && require.s.contexts._ && require.s.contexts._.config && require.s.contexts._.config.baseUrl); }
        catch (e) { return false; }
    }
    function reloadCart(tryN) {
        tryN = tryN || 0;
        try {
            if (!mageReady()) { if (tryN < 60) setTimeout(function() { reloadCart(tryN + 1); }, 250); return; }
            require(["Magento_Customer/js/customer-data"], function(cd) {
                try {
                    cd.invalidate(["cart", "messages", "customer", "directory-data"]);
                    var d = cd.reload(["cart", "messages", "customer"], true);
                    var done = function() {
                        try {
                            var c = cd.get("cart")();
                            var licznik = (c && c.summary_count != null) ? c.summary_count : -1;
                            if (window.SklepikPost) window.SklepikPost({ type: 'KOSZYK_ODSWIEZONY', licznik: licznik });
                        } catch (e2) {}
                    };
                    if (d && typeof d.always === 'function') d.always(done); else setTimeout(done, 900);
                } catch (e) { if (tryN < 60) setTimeout(function() { reloadCart(tryN + 1); }, 300); }
            }, function() { if (tryN < 60) setTimeout(function() { reloadCart(tryN + 1); }, 300); });
        } catch (e) { if (tryN < 60) setTimeout(function() { reloadCart(tryN + 1); }, 250); }
    }
    reloadCart(0);
    true;
})();
"""

    /**
     * Stały obserwator: po ręcznym kliknięciu „Dodaj do koszyka” wymusza świeżą
     * sekcję cart (minicart). Install jest idempotentny (__sklepikKoszykObs).
     */
    const val OBSERWATOR_DODAWANIA = """
(function() {
    if (window.__sklepikKoszykObs) return true;
    window.__sklepikKoszykObs = true;
    function mageReadyObs() {
        try { return !!(window.require && require.s && require.s.contexts && require.s.contexts._ && require.s.contexts._.config && require.s.contexts._.config.baseUrl); }
        catch (e) { return false; }
    }
    function reloadCartObs(tryN) {
        tryN = tryN || 0;
        try {
            if (!mageReadyObs()) { if (tryN < 40) setTimeout(function() { reloadCartObs(tryN + 1); }, 300); return; }
            require(["Magento_Customer/js/customer-data"], function(cd) {
                try {
                    cd.invalidate(["cart", "messages", "customer", "directory-data"]);
                    cd.reload(["cart", "messages", "customer"], true);
                } catch (e) { if (tryN < 40) setTimeout(function() { reloadCartObs(tryN + 1); }, 300); }
            }, function() { if (tryN < 40) setTimeout(function() { reloadCartObs(tryN + 1); }, 300); });
        } catch (e) { if (tryN < 40) setTimeout(function() { reloadCartObs(tryN + 1); }, 300); }
    }
    function czyCartAdd(u) {
        try { return !!u && (String(u).indexOf('/checkout/cart/add') >= 0 || String(u).indexOf('/cart/add') >= 0); }
        catch (e) { return false; }
    }
    document.addEventListener('click', function(ev) {
        try {
            var t = ev.target;
            var btn = t && t.closest && t.closest('button.action.tocart, button[data-role="tocart"], a.action.tocart');
            if (!btn) btn = t && t.closest && t.closest('form[data-role="tocart-form"] button[type="submit"], form#product_addtocart_form button[type="submit"]');
            if (!btn) return;
            setTimeout(function() { reloadCartObs(0); }, 1200);
            setTimeout(function() { reloadCartObs(0); }, 3000);
        } catch (e) {}
    }, true);
    try {
        var _open = XMLHttpRequest.prototype.open;
        XMLHttpRequest.prototype.open = function(m, u) {
            var self = this;
            if (czyCartAdd(u)) {
                self.addEventListener('load', function() {
                    try { if (self.status >= 200 && self.status < 400) reloadCartObs(0); } catch (e) {}
                });
            }
            return _open.apply(this, arguments);
        };
    } catch (e) {}
    try {
        if (window.fetch) {
            var _fetch = window.fetch;
            window.fetch = function(i, init) {
                var url = (typeof i === 'string') ? i : (i && i.url);
                var p = _fetch.apply(this, arguments);
                if (czyCartAdd(url) && p && typeof p.then === 'function') {
                    p.then(function(r) {
                        try { if (r && r.status >= 200 && r.status < 400) reloadCartObs(0); } catch (e) {}
                    }).catch(function() {});
                }
                return p;
            };
        }
    } catch (e) {}
    true;
})();
"""

    fun skryptDodajProdukt(url: String): String {
        // Bez org.json (stub na JVM w unit testach): URL jest walidowany wcześniej,
        // a cudzysłowy/backslash usuwamy ręcznie.
        val json = "\"" + url.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        return """
        window.location.href = $json;
        true;
    """.trimIndent()
    }

    /**
     * Po wejściu na kartę produktu — czeka aż DOM/Magento domknie formularz,
     * dopiero wtedy jedno kliknięcie „Dodaj do koszyka” (bez strzału w pustkę).
     */
    const val KLIKNIJ_DODAJ_DO_KOSZYKA = """
(function() {
    if (window.__sklepikDodajeTeraz) {
        return true;
    }
    window.__sklepikDodajeTeraz = true;
    var start = Date.now();
    var maxMs = 18000;
    var gotowyOd = 0;
    var minStabilnyMs = 450;
    var licznik0 = -1;
    var kliknieto = false;
    var liczbaInterwal = null;
    var potwierdzono = false;

    function post(sukces, info, licznik) {
        if (!window.SklepikPost) return;
        var o = { type: 'KOSZYK_DODANO', sukces: !!sukces, info: info || '' };
        if (typeof licznik === 'number') o.licznik = licznik;
        window.SklepikPost(o);
    }
    function resetFlag() {
        window.__sklepikDodajeTeraz = false;
    }
    function licznikDOM() {
        var el = document.querySelector('.minicart-wrapper .counter-number, [data-block="minicart"] .counter-number, .counter.qty .counter-number, .counter-number');
        if (!el) return -1;
        var cyfry = ((el.textContent || '') + '').replace(/[^\d]/g, '');
        if (!cyfry) return -1;
        var n = parseInt(cyfry, 10);
        return isNaN(n) ? -1 : n;
    }
    function czySukcesTekst() {
        var tekst = ((document.body && (document.body.innerText || document.body.textContent)) || '').toLowerCase();
        return tekst.indexOf('dodano do koszyka') >= 0 ||
            tekst.indexOf('produkt został dodany') >= 0 ||
            tekst.indexOf('added to cart') >= 0;
    }
    function zakoncz(sukces, info, licznik) {
        if (potwierdzono) return;
        potwierdzono = true;
        if (liczbaInterwal) { clearInterval(liczbaInterwal); liczbaInterwal = null; }
        resetFlag();
        post(sukces, info, licznik);
    }
    function obserwujPotwierdzenie() {
        if (liczbaInterwal) clearInterval(liczbaInterwal);
        var od = Date.now();
        liczbaInterwal = setInterval(function() {
            var l = licznikDOM();
            var href = (location.href || '').toLowerCase();
            if (href.indexOf('/checkout/cart') >= 0) { zakoncz(true, 'OK_STRONA_KOSZYKA', l); return; }
            if (czySukcesTekst()) { zakoncz(true, 'OK', l); return; }
            if (l >= 0 && licznik0 >= 0 && l > licznik0) { zakoncz(true, 'OK_LICZNIK', l); return; }
            if (Date.now() - od > 10000) { zakoncz(false, 'BRAK_POTWIERDZENIA', l); }
        }, 400);
    }
    function widoczny(el) {
        if (!el) return false;
        if (el.disabled) return false;
        if (el.getAttribute && el.getAttribute('disabled') != null) return false;
        if (el.classList && (el.classList.contains('disabled') || el.classList.contains('loading'))) return false;
        var st = window.getComputedStyle ? window.getComputedStyle(el) : null;
        if (st && (st.visibility === 'hidden' || st.display === 'none' || st.opacity === '0')) return false;
        return !!(el.offsetWidth || el.offsetHeight || el.getClientRects().length);
    }
    function znajdzPrzycisk() {
        var btn = document.querySelector('#product-addtocart-button') ||
            document.querySelector('form#product_addtocart_form button.action.tocart') ||
            document.querySelector('button.action.tocart#product-addtocart-button') ||
            document.querySelector('button[data-role="tocart"]');
        if (!btn) {
            var all = document.querySelectorAll('button.action.tocart, button[type="submit"]');
            for (var i = 0; i < all.length; i++) {
                var t = ((all[i].textContent || '') + '').toLowerCase().replace(/\s+/g, ' ').trim();
                if (t.indexOf('dodaj do koszyka') >= 0 || t.indexOf('add to cart') >= 0) {
                    btn = all[i];
                    break;
                }
            }
        }
        return btn;
    }
    function stronaProduktuGotowa() {
        var form = document.querySelector('form#product_addtocart_form, form[data-role="tocart-form"]');
        var btn = znajdzPrzycisk();
        if (!btn || !widoczny(btn)) return null;
        // Magento: przycisk bywa w DOM zanim widget catalogAddToCart się podłączy
        if (!form && !document.querySelector('.product-info-main, .product-add-form, #product_addtocart_form')) {
            return null;
        }
        if (document.readyState !== 'complete' && document.readyState !== 'interactive') return null;
        return btn;
    }
    function niedostepnyBezFormy() {
        var url = (location.href || '').toLowerCase();
        var tekst = ((document.body && (document.body.innerText || document.body.textContent)) || '').toLowerCase();
        var maForme = !!document.querySelector('#product-addtocart-button, form#product_addtocart_form, form[data-role="tocart-form"]');
        if (maForme) return null;
        if (url.indexOf('/noroute') >= 0 || url.indexOf('404') >= 0) return 'STRONA_404';
        if (!!document.querySelector('.stock.unavailable, .out-of-stock, .product-info-stock-sku .unavailable')) {
            return 'BRAK_PRODUKTU';
        }
        if (/nie\s*znaleziono|strona nie istnieje|out of stock|produkt.*niedost/.test(tekst)) {
            return 'BRAK_PRODUKTU';
        }
        return null;
    }
    function kliknijRaz(el) {
        try {
            el.focus();
            el.click();
            return true;
        } catch (e) {
            try {
                var ev = new MouseEvent('click', { bubbles: true, cancelable: true, view: window });
                el.dispatchEvent(ev);
                return true;
            } catch (e2) { return false; }
        }
    }
    function tick() {
        if (!window.__sklepikDodajeTeraz) return;
        var brak = niedostepnyBezFormy();
        if (brak) {
            zakoncz(false, brak);
            return;
        }
        if (kliknieto) return;
        var btn = stronaProduktuGotowa();
        if (btn) {
            if (licznik0 < 0) licznik0 = licznikDOM();
            if (!gotowyOd) gotowyOd = Date.now();
            if (Date.now() - gotowyOd >= minStabilnyMs) {
                if (kliknijRaz(btn)) {
                    kliknieto = true;
                    obserwujPotwierdzenie();
                    return;
                }
            }
        } else {
            gotowyOd = 0;
        }
        if (Date.now() - start > maxMs) {
            zakoncz(false, znajdzPrzycisk() ? 'BRAK_POTWIERDZENIA' : 'BRAK_PRZYCISKU');
            return;
        }
        setTimeout(tick, 350);
    }
    setTimeout(tick, 200);
    true;
})();
"""

    /**
     * Wariant kliknięcia z ilością — po załadowaniu strony produktu ustawia
     * pole qty (Magento: input#qty.qty) przed kliknięciem przycisku.
     */
    fun skryptKliknijDodajZIloscia(ilosc: Int): String {
        val bezpieczna = ilosc.coerceIn(1, 10000)
        val qtyJson = "\"" + bezpieczna.toString() + "\""
        return """
(function() {
    var v = $qtyJson;
    var inp = document.querySelector('#qty.qty, input[name="qty"], input[data-role="qty"]');
    if (inp) {
        inp.value = v;
        inp.dispatchEvent(new Event('input', { bubbles: true }));
        inp.dispatchEvent(new Event('change', { bubbles: true }));
    }
    return true;
})();
""" + KLIKNIJ_DODAJ_DO_KOSZYKA
    }

    const val URL_KOSZYKA = "https://sklepfirmowyunilever.pl/checkout/cart/"
}
