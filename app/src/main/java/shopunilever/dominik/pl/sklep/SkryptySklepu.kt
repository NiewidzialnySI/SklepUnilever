package shopunilever.dominik.pl.sklep

import org.json.JSONObject

/**
 * Skrypty JS wstrzykiwane do WebView — port z Harmonogramu (webview-skrypty).
 * Klucz: WYKRYJ / SESJA — decyzja po DOM, nie po URL.
 */
object SkryptySklepu {

    const val MOSTEK = """
(function() {
    if (window.__sklepikMostek) return;
    window.__sklepikMostek = true;
    window.SklepikPost = function(obj) {
        try {
            if (window.AndroidBridge && window.AndroidBridge.onWiadomosc) {
                window.AndroidBridge.onWiadomosc(JSON.stringify(obj));
            }
        } catch (e) {}
    };
    window.SklepikLog = function(msg) {
        window.SklepikPost({ type: 'LOG', msg: String(msg) });
    };
    true;
})();
"""

    /** Lepsza skala / viewport na telefonie — mniej „desktopowej” strony w WebView. */
    const val RESPONSYWNOSC = """
(function() {
    if (window.__sklepikResponsywnoscGotowa) {
        return true;
    }
    try {
        var m = document.querySelector('meta[name="viewport"]');
        if (!m) {
            m = document.createElement('meta');
            m.setAttribute('name', 'viewport');
            (document.head || document.documentElement).appendChild(m);
        }
        m.setAttribute('content', 'width=device-width, initial-scale=1.0, maximum-scale=5.0, user-scalable=yes, viewport-fit=cover');
        document.documentElement.style.setProperty('-webkit-text-size-adjust', '100%');
        document.body && document.body.style.setProperty('max-width', '100vw');
        document.body && document.body.style.setProperty('overflow-x', 'auto');
        window.__sklepikResponsywnoscGotowa = true;
    } catch (e) {}
    true;
})();
"""

    /**
     * Ekstrakcja produktów z listy Nowości (evaluateJavascript, bez bridge).
     * Limit 200 na stronę; zwraca nextPageUrl przy paginacji Magento.
     * NEEDS_LOGIN gdy formularz access; COMPLETE / PARTIAL / ERROR.
     */
    const val EXTRACT_NOWOSCI = """
(function() {
    'use strict';

    var LIMIT = 200;
    var CHUNK_SIZE = 20;

    function result(status, items, reason, nextPageUrl) {
        return JSON.stringify({
            type: 'NOWOSCI_EXPORT',
            schemaVersion: 2,
            status: status,
            reason: reason || '',
            complete: status === 'COMPLETE',
            count: items.length,
            chunkSize: CHUNK_SIZE,
            chunks: Math.ceil(items.length / CHUNK_SIZE),
            nextPageUrl: nextPageUrl || '',
            items: items
        });
    }

    function text(el, max) {
        if (!el) return '';
        return (el.textContent || '')
            .replace(/\s+/g, ' ')
            .trim()
            .slice(0, max);
    }

    function safeUrl(raw, onlyShop) {
        if (!raw) return '';
        try {
            var url = new URL(raw, location.href);
            if (url.protocol !== 'https:') return '';
            if (url.username || url.password) return '';
            if (url.port && url.port !== '443') return '';
            var host = url.hostname.toLowerCase();
            if (onlyShop) {
                if (
                    host !== 'sklepfirmowyunilever.pl' &&
                    host !== 'www.sklepfirmowyunilever.pl'
                ) {
                    return '';
                }
            }
            url.hash = '';
            return url.href.slice(0, 2048);
        } catch (e) {
            return '';
        }
    }

    function pickLargestFromSrcset(attr) {
        if (!attr) return '';
        var best = '';
        var bestW = -1;
        var parts = String(attr).split(',');
        for (var pi2 = 0; pi2 < parts.length; pi2++) {
            var token = parts[pi2].trim();
            if (!token) continue;
            var sp = token.split(/\s+/);
            var candUrl = sp[0];
            if (!candUrl) continue;
            var w = 0;
            if (sp.length > 1) {
                var m = sp[1].match(/^(\d+(?:\.\d+)?)(w|x)$/);
                if (m) {
                    var val = parseFloat(m[1]);
                    w = (m[2] === 'x') ? Math.round(val * 400) : val;
                }
            }
            if (w > bestW) { bestW = w; best = candUrl; }
        }
        return best;
    }

    function bestImageUrl(img) {
        // Audyt jakości: currentSrc dla karty listingu to miniaturka Magento
        // (280-700px). Wolimy największy wariant z srcset/data-srcset —
        // strona sama deklaruje te pliki, więc na pewno istnieją.
        var raw = pickLargestFromSrcset(img.getAttribute('data-srcset'))
            || pickLargestFromSrcset(img.getAttribute('srcset'))
            || img.currentSrc
            || img.getAttribute('data-src')
            || img.getAttribute('data-original')
            || img.getAttribute('src');
        return safeUrl(raw, false);
    }

    function priceMinor(raw) {
        if (!raw) return null;
        var cleaned = raw.replace(/\s/g, '').replace(/[^\d,.]/g, '');
        if (!cleaned) return null;
        var normalized = cleaned.replace(/\./g, '').replace(',', '.');
        var number = Number(normalized);
        if (!Number.isFinite(number) || number < 0) return null;
        return Math.round(number * 100);
    }

    var host = location.hostname.toLowerCase();
    if (
        host !== 'sklepfirmowyunilever.pl' &&
        host !== 'www.sklepfirmowyunilever.pl'
    ) {
        return result('ERROR', [], 'INVALID_HOST');
    }
    if (location.protocol !== 'https:') {
        return result('ERROR', [], 'INVALID_PROTOCOL');
    }
    // Ścieżka: preferuj /nowosci*, ale pozwól też na home (HIT/widget) jako fallback.

    if (
        document.querySelector('#access_email') ||
        document.querySelector('#access_token') ||
        document.querySelector('input[name="login[password]"]')
    ) {
        return result('NEEDS_LOGIN', [], 'LOGIN_FORM');
    }

    var cards = document.querySelectorAll(
        '.products-grid .product-item, .products-list .product-item, ' +
        'ol.products .product-item, li.product-item, .product-item, ' +
        '.block-products-list .product-item, .widget .product-item, ' +
        'li.item.product, .item.product.product-item'
    );

    // Fallback: same listing links without product-item wrapper (Page Builder).
    if (!cards.length) {
        cards = document.querySelectorAll(
            'a.product-item-link, a.product-item-photo'
        );
    }

    if (!cards.length) {
        var hint = (document.body && document.body.innerText)
            ? document.body.innerText.slice(0, 80).replace(/\s+/g, ' ')
            : '';
        return result(
            'ERROR',
            [],
            'NO_PRODUCT_CARDS:' + location.pathname + ':' + hint
        );
    }

    var items = [];
    var seen = Object.create(null);

    for (var i = 0; i < cards.length && items.length < LIMIT; i++) {
        var card = cards[i];
        var link = card;
        if (!(card.tagName && card.tagName.toLowerCase() === 'a')) {
            link = card.querySelector('a.product-item-link') ||
                card.querySelector('a.product-item-photo') ||
                card.querySelector('a[href*=".html"]');
        }
        if (!link) continue;

        var productUrl = safeUrl(link.getAttribute('href'), true);
        if (!productUrl || seen[productUrl]) continue;

        var nameEl = card.querySelector('.product-item-name, a.product-item-link');
        var name = text(nameEl || link, 200);
        if (!name) continue;

        var priceElement = card.querySelector('.price-box .price, .price');
        var priceText = text(priceElement, 40);

        var image = card.querySelector('img.product-image-photo, img');
        var imageUrl = image ? bestImageUrl(image) : '';

        var brandElement = card.querySelector('[data-brand], .product-brand, .brand');
        var brand = brandElement
            ? (brandElement.getAttribute('data-brand') || text(brandElement, 80))
            : '';
        // Znane marki Unilever — NIE bierz pierwszego słowa nazwy (Żel/Sos/Nawilżający).
        var known = [
            'Love Beauty and Planet','Seventh Generation',"Ben & Jerry's","Ben&Jerry's",
            "Carte d'Or","Hellmann's",'Hellmanns','Coccolino','Domestos','Tresemmé',
            'Tresemme','Timotei','Sunsilk','Vaseline','Rexona','Signal','Zendium',
            'Mentadent','Prodent','Closeup','Lifebuoy','Magnum','Algida','Cornetto',
            'Lipton','Knorr','Dove','AXE','Axe','Lynx','Cif','Vim','Surf','Skip',
            'Lux',"Pond's",'Ponds','Simple','Maille','Becel','Flora','Rama','Kasia',
            'Delma','Saga','Clear','Cillit','Svelto'
        ];
        var hay = ((brand || '') + ' ' + name).toLowerCase();
        var matched = '';
        for (var bi = 0; bi < known.length; bi++) {
            if (hay.indexOf(known[bi].toLowerCase()) >= 0) {
                matched = known[bi];
                break;
            }
        }
        if (matched) {
            brand = matched;
        } else {
            var stop = {
                'zel':1,'żel':1,'sos':1,'krem':1,'pasta':1,'spray':1,'dezodorant':1,
                'zestaw':1,'nawilzajacy':1,'nawilżający':1,'szampon':1,'plyn':1,'płyn':1
            };
            var raw0 = (brand || '').trim();
            var low0 = raw0.toLowerCase();
            if (!raw0 || stop[low0] || raw0.length < 3) brand = '';
        }

        var sku = card.getAttribute('data-product-sku');
        var productId = card.getAttribute('data-product-id') || sku || productUrl;
        productId = String(productId).slice(0, 160);
        // EAN/GTIN tylko z jawnych atrybutów — nie zgadujemy z SKU.
        var eanRaw = card.getAttribute('data-ean')
            || card.getAttribute('data-gtin')
            || card.getAttribute('data-product-ean')
            || card.getAttribute('data-product-gtin');
        var ean = null;
        if (eanRaw) {
            var digits = String(eanRaw).replace(/\D/g, '');
            if (digits.length >= 8 && digits.length <= 18) ean = digits;
        }
        seen[productUrl] = true;

        items.push({
            id: productId,
            name: name,
            brand: brand.slice(0, 80),
            priceText: priceText,
            priceMinor: priceMinor(priceText),
            currency: 'PLN',
            imageUrl: imageUrl,
            productUrl: productUrl,
            sku: sku ? String(sku).slice(0, 100) : null,
            ean: ean
        });
    }

    if (!items.length) {
        return result('ERROR', [], 'NO_VALID_PRODUCTS', '');
    }

    var nextUrl = '';
    var next = document.querySelector(
        '.pages .action.next:not(.disabled), ' +
        '.pages a.action.next, ' +
        'a.action.next[href], ' +
        '.toolbar-products .pages a.next'
    );
    if (next && !next.classList.contains('disabled')) {
        nextUrl = safeUrl(next.getAttribute('href'), true);
    }
    if (!nextUrl) {
        var pageLinks = document.querySelectorAll(
            '.pages a.page, .pages li.item a, .toolbar .pages a'
        );
        var currentPage = 1;
        try {
            var u = new URL(location.href);
            var p = parseInt(u.searchParams.get('p') || '1', 10);
            if (Number.isFinite(p) && p > 0) currentPage = p;
        } catch (e) {}
        for (var pi = 0; pi < pageLinks.length; pi++) {
            var pl = pageLinks[pi];
            var num = parseInt((pl.textContent || '').trim(), 10);
            if (num === currentPage + 1) {
                nextUrl = safeUrl(pl.getAttribute('href'), true);
                if (nextUrl) break;
            }
        }
    }

    // Fallback: zbuduj ?p=N+1 gdy toolbar ma kolejne numery stron.
    if (!nextUrl) {
        try {
            var cur = 1;
            var u2 = new URL(location.href);
            var p2 = parseInt(u2.searchParams.get('p') || '1', 10);
            if (Number.isFinite(p2) && p2 > 0) cur = p2;
            var nums = [];
            var pageNodes = document.querySelectorAll(
                '.pages li a, .pages a.page, .toolbar-amount, .pages .item'
            );
            for (var ni = 0; ni < pageNodes.length; ni++) {
                var nn = parseInt((pageNodes[ni].textContent || '').trim(), 10);
                if (Number.isFinite(nn)) nums.push(nn);
            }
            var maxPage = 0;
            for (var mj = 0; mj < nums.length; mj++) {
                if (nums[mj] > maxPage) maxPage = nums[mj];
            }
            if (maxPage > cur) {
                u2.searchParams.set('p', String(cur + 1));
                nextUrl = safeUrl(u2.href, true);
            }
        } catch (e2) {}
    }

    if (nextUrl) {
        return result('PARTIAL', items, 'PAGINATION_REQUIRED', nextUrl);
    }
    return result('COMPLETE', items, '', '');
})();
"""

    /**
     * Minimalny ciemny paint przed pełnym CIEMNY_MOTYW (FOUC / biały flash).
     * Wstrzykiwać z onPageStarted oraz Document Start (WebViewCompat).
     * Działa tylko gdy flaga su_ciemny=1 (cookie / localStorage) — domyślnie jasny.
     */
    const val CIEMNY_MOTYW_WCZESNY = """
(function() {
    'use strict';
    var host = (window.location.hostname || '').toLowerCase();
    if (host !== 'sklepfirmowyunilever.pl' && host !== 'www.sklepfirmowyunilever.pl') {
        return true;
    }
    function chceCiemny() {
        try {
            if (localStorage.getItem('su_ciemny') === '1') return true;
        } catch (e0) {}
        try {
            return /(?:^|;\\s*)su_ciemny=1(?:;|$)/.test(document.cookie || '');
        } catch (e1) {}
        return false;
    }
    if (!chceCiemny()) return true;
    var ID = 'sklep-unilever-dark-early';
    function maluj() {
        try {
            var root = document.documentElement;
            if (root) {
                root.classList.add('su-dark-pending');
                root.style.setProperty('background', '#0B1018', 'important');
                root.style.setProperty('background-color', '#0B1018', 'important');
                root.style.setProperty('color-scheme', 'dark');
            }
            if (document.body) {
                document.body.style.setProperty('background', '#0B1018', 'important');
                document.body.style.setProperty('background-color', '#0B1018', 'important');
            }
            if (document.getElementById(ID)) return;
            var s = document.createElement('style');
            s.id = ID;
            s.textContent =
                'html,body,.page-wrapper,.page-main,.columns,.column.main,.main,' +
                '.page-content,.main-container,.container,.content-wrapper,' +
                'header.page-header,.page-header,.page-header .header.content{' +
                'background:#0B1018!important;background-color:#0B1018!important;' +
                'color-scheme:dark}' +
                'html.su-dark-pending body{opacity:0!important}';
            (document.head || document.documentElement).appendChild(s);
            // Awaria: odkryj treść gdy pełny motyw nie dojdzie
            setTimeout(function() {
                try { document.documentElement.classList.remove('su-dark-pending'); } catch (e2) {}
            }, 2800);
        } catch (e) {}
    }
    maluj();
    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', maluj, { once: true });
    }
    true;
})();
"""

    /** Flaga cookie+localStorage dla Document Start (anti-FOUC między stronami). */
    fun skryptUstawFlageCiemnego(ciemny: Boolean): String {
        val v = if (ciemny) "1" else "0"
        return """
(function() {
    try {
        if ('$v' === '1') localStorage.setItem('su_ciemny', '1');
        else localStorage.removeItem('su_ciemny');
    } catch (e) {}
    try {
        document.cookie = 'su_ciemny=$v; path=/; max-age=${if (ciemny) 31536000 else 0}; Secure; SameSite=Lax';
    } catch (e2) {}
    true;
})();
true;
""".trimIndent()
    }

    /** Usuwa style ciemnego motywu — powrót do jasnego Magento. */
    const val JASNY_MOTYW = """
(function() {
    'use strict';
    var host = (window.location.hostname || '').toLowerCase();
    if (host !== 'sklepfirmowyunilever.pl' && host !== 'www.sklepfirmowyunilever.pl') {
        return true;
    }
    [
        'sklep-unilever-dark-v7',
        'sklep-unilever-dark-early',
        'sklep-unilever-dark-v1',
        'sklep-unilever-dark-v2',
        'sklep-unilever-dark-v3',
        'sklep-unilever-dark-v4',
        'sklep-unilever-dark-v5',
        'sklep-unilever-dark-v6',
        'sklep-unilever-dark-v6b',
        'sklep-unilever-hide-promo-banners'
    ].forEach(function(id) {
        var el = document.getElementById(id);
        if (el && el.parentNode) el.parentNode.removeChild(el);
    });
    try {
        document.documentElement.removeAttribute('data-sklep-unilever-theme');
        document.documentElement.classList.remove('su-dark-pending');
        document.documentElement.style.removeProperty('background');
        document.documentElement.style.removeProperty('background-color');
        document.documentElement.style.removeProperty('color-scheme');
        if (document.body) {
            document.body.style.removeProperty('background');
            document.body.style.removeProperty('background-color');
            document.body.style.removeProperty('opacity');
        }
    } catch (e) {}
    try { localStorage.removeItem('su_ciemny'); } catch (e2) {}
    try { document.cookie = 'su_ciemny=0; path=/; max-age=0; Secure; SameSite=Lax'; } catch (e3) {}
    try {
        if (window.__sklepUnileverDarkObs) {
            window.__sklepUnileverDarkObs.disconnect();
            window.__sklepUnileverDarkObs = null;
        }
        window.__sklepUnileverPackshotBusy = false;
    } catch (e4) {}
    true;
})();
true;
"""

    /**
     * Ciemny motyw Magento w WebView (dark-v7).
     * Paleta CSS variables + skan ciemnego tekstu na ciemnym tle;
     * agresywny skan białych/near-white paneli CSS + footer/header-menu;
     * packshoty JPEG: edge flood-fill (genoffice/dealpha), bez dilacji dziurawiącej biel;
     * bez PayU (host check).
     * Podzielone na części — limit JVM UTF8 string (~65KB).
     */
    private const val CIEMNY_MOTYW_A = """
(function() {
    'use strict';

    var STYLE_ID = 'sklep-unilever-dark-v7';
    var SU_BG = '#0B1018';
    var SU_SURFACE = '#151D29';
    var SU_TEXT = '#F2F6FB';
    var SU_MUTED = '#C5D0DE';
    var SU_LINK = '#9AD8FF';

    var host = (window.location.hostname || '').toLowerCase();

    var sklepDozwolony =
        host === 'sklepfirmowyunilever.pl' ||
        host === 'www.sklepfirmowyunilever.pl';

    if (!sklepDozwolony) return true;

    [
        'sklep-unilever-dark-v1',
        'sklep-unilever-dark-v2',
        'sklep-unilever-dark-v3',
        'sklep-unilever-dark-v4',
        'sklep-unilever-dark-v5',
        'sklep-unilever-dark-v6',
        'sklep-unilever-dark-v6b'
    ].forEach(function(id) {
        var poprzedni = document.getElementById(id);
        if (poprzedni) poprzedni.remove();
    });

    function wymusCiemneTloWczesne(el) {
        if (!el || !el.style) return;
        try {
            el.style.setProperty('background', SU_SURFACE, 'important');
            el.style.setProperty('background-color', SU_SURFACE, 'important');
            el.style.setProperty('background-image', 'none', 'important');
            el.style.setProperty('color', SU_TEXT, 'important');
            el.style.setProperty('-webkit-text-fill-color', SU_TEXT, 'important');
        } catch (e0) {}
    }

    function jestBialeTloComputed(el) {
        try {
            var bg = (window.getComputedStyle(el).backgroundColor || '').replace(/\s/g, '');
            var m = bg.match(/^rgba?\((\d+),(\d+),(\d+)(?:,([0-9.]+))?\)/i);
            if (!m) return false;
            var r = +m[1], g = +m[2], b = +m[3];
            var a = m[4] === undefined ? 1 : +m[4];
            if (a < 0.25) return false;
            var L = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255;
            return L >= 0.78 || (r >= 220 && g >= 220 && b >= 220);
        } catch (eL) {
            return false;
        }
    }

    function naprawBialePaneleWczesne() {
        var skip = { IMG:1, PICTURE:1, VIDEO:1, CANVAS:1, SVG:1, IFRAME:1, SCRIPT:1, STYLE:1, PATH:1, BR:1 };
        var all = document.querySelectorAll('body *');
        for (var i = 0; i < all.length; i++) {
            var el = all[i];
            if (skip[el.tagName]) continue;
            if (!jestBialeTloComputed(el)) continue;
            wymusCiemneTloWczesne(el);
        }
    }

    function naprawMenuDrawerWczesne() {
        var roots = document.querySelectorAll(
            '.navigation-mobile, .nav-mobile-container, .nav-mobile-container.sidebar-type, .nav-sections, .sm-megamenu2, .header-menu, .page-footer, .footer'
        );
        for (var ri = 0; ri < roots.length; ri++) {
            var root = roots[ri];
            wymusCiemneTloWczesne(root);
            var kids = root.querySelectorAll('ul, li, a, span, .submenu, div, section, footer');
            for (var kj = 0; kj < kids.length; kj++) wymusCiemneTloWczesne(kids[kj]);
        }
        naprawBialePaneleWczesne();
    }

    // Retry z Androida: styl już jest → i tak dociśnij białe panele / tekst / menu NineBits.
    if (document.getElementById(STYLE_ID)) {
        naprawMenuDrawerWczesne();
        try { if (window.__sklepUnileverDarkRefresh) window.__sklepUnileverDarkRefresh(); } catch (eDr) {}
        try { if (window.__sklepUnileverPackshotBg) window.__sklepUnileverPackshotBg(); } catch (eR) {}
        return true;
    }

    var css = `
        :root {
            color-scheme: dark;

            --su-bg: #0B1018;
            --su-surface: #151D29;
            --su-surface-2: #101824;
            --su-surface-3: #1B2635;
            --su-border: #3D5168;

            --su-text: #F2F6FB;
            --su-muted: #C5D0DE;
            --su-caption: #D5DEE9;
            --su-icon: #E8EEF7;

            --su-accent: #5FC0F7;
            --su-link: #9AD8FF;
            --su-success: #65D6A1;
            --su-warning: #F0C36A;
            --su-error: #FF8E96;
            --su-danger-text: #FFB4BA;
        }

        /* =========================================
           01. GŁÓWNE TŁO MAGENTO
           ========================================= */

        html,
        body,
        .page-wrapper,
        .page-main,
        .columns,
        .column.main,
        .main,
        .page-content,
        .main-container,
        .container,
        .content-wrapper {
            background-color: var(--su-bg) !important;
            color: var(--su-text) !important;
        }

        /* =========================================
           02. HEADER MAGENTO
           ========================================= */

        .page-header,
        header.page-header,
        .page-header .header,
        .page-header .header.content,
        .header.content,
        .header.panel,
        .panel.header,
        .panel.wrapper,
        .header.panel.wrapper,
        .header-wrapper,
        .header-container,
        .header-main,
        .header-top,
        .header-bottom,
        .header-middle,
        .header-inner,
        .header-wrapper .container,
        .page-header .container,
        .page-header .content,
        .header.content .container,
        .header.panel .container,
        .header.panel .header.links,
        .header.links,
        .header.links li,
        .header.links a,
        .sticky-header,
        .page-header.sticky {
            background-color: var(--su-surface) !important;
            color: var(--su-text) !important;
            border-color: var(--su-border) !important;
        }

        .page-header::before,
        .page-header::after,
        .header-wrapper::before,
        .header-wrapper::after,
        .header.content::before,
        .header.content::after {
            background-color: transparent !important;
        }

        .page-header a,
        .header.content a,
        .header.panel a,
        .header.links a,
        .header .action,
        .header .action span,
        .header .label,
        .header .customer-name,
        .header .customer-welcome {
            color: var(--su-text) !important;
        }

        /* Logo: invert w sekcji DARK V4 (nie filter:none tutaj). */

        /* =========================================
           03. WYSZUKIWARKA
           ========================================= */

        .block-search,
        .block-search .block,
        .block-search .block-content,
        .block-search .field,
        .block-search .control,
        .block-search .actions,
        .block-search form,
        .search-wrapper,
        .search-container,
        .search-form,
        .search-box,
        .search-autocomplete,
        .search-autocomplete ul,
        .search-autocomplete li,
        #search_autocomplete,
        #search_autocomplete ul,
        #search_autocomplete li {
            background-color: var(--su-surface) !important;
            color: var(--su-text) !important;
            border-color: var(--su-border) !important;
        }

        #search,
        input#search,
        input[name="q"],
        .block-search input,
        .block-search input[type="text"],
        .block-search input[type="search"],
        .search-form input,
        .search-box input {
            background-color: var(--su-surface-2) !important;
            color: var(--su-text) !important;
            border: 1px solid var(--su-border) !important;
            caret-color: var(--su-accent) !important;
        }

        #search::placeholder,
        input[name="q"]::placeholder,
        .block-search input::placeholder {
            color: var(--su-muted) !important;
            opacity: 1 !important;
        }

        .block-search .action.search,
        .block-search button.action.search,
        .search-form button,
        .search-box button {
            background-color: var(--su-surface-3) !important;
            color: var(--su-text) !important;
            border-color: var(--su-border) !important;
        }

        .block-search .action.search::before,
        .block-search .action.search span,
        .search-form button::before {
            color: var(--su-accent) !important;
        }

        .search-autocomplete li:hover,
        .search-autocomplete li.selected,
        #search_autocomplete li:hover {
            background-color: var(--su-surface-3) !important;
        }

        /* =========================================
           04. NAWIGACJA I MENU
           ========================================= */

        .navigation,
        .nav-sections,
        .sections.nav-sections,
        .nav-sections-item-content,
        .nav-sections-item-content > .navigation,
        .navigation ul,
        .navigation li,
        .navigation .level0,
        .navigation .submenu,
        .navigation .submenu li,
        .navigation .submenu a,
        .menu-wrapper,
        .menu-container,
        .menu-content,
        .category-navigation {
            background-color: var(--su-surface) !important;
            color: var(--su-text) !important;
            border-color: var(--su-border) !important;
        }

        .navigation a,
        .nav-sections a,
        .navigation .level0 > a,
        .navigation .submenu a {
            color: var(--su-text) !important;
        }

        .navigation a:hover,
        .navigation .active > a {
            color: var(--su-link) !important;
        }

        /* =========================================
           05. BREADCRUMBS
           ========================================= */

        .breadcrumbs,
        .breadcrumbs .items,
        .breadcrumbs .items > li,
        .breadcrumbs .item,
        .breadcrumbs .item a,
        .breadcrumbs .item strong,
        .page-main > .breadcrumbs,
        .page-wrapper > .breadcrumbs,
        .breadcrumbs-wrapper,
        .breadcrumb-container,
        .breadcrumb-wrapper,
        .catalog-product-view .breadcrumbs,
        .catalog-category-view .breadcrumbs {
            background-color: var(--su-bg) !important;
            color: var(--su-muted) !important;
            border-color: var(--su-border) !important;
        }

        .breadcrumbs a {
            color: var(--su-link) !important;
        }

        .breadcrumbs strong {
            color: var(--su-text) !important;
        }

        .breadcrumbs .item:not(:last-child)::after {
            color: var(--su-muted) !important;
        }

        /* =========================================
           06. GÓRNA CZĘŚĆ PRODUKTU
           ========================================= */

        .catalog-product-view,
        .catalog-product-view .page-wrapper,
        .catalog-product-view .page-main,
        .catalog-product-view .columns,
        .catalog-product-view .column.main,
        .catalog-product-view .product-info-main,
        .catalog-product-view .product-info-price,
        .catalog-product-view .product-add-form,
        .catalog-product-view .product-options-wrapper,
        .catalog-product-view .product-options-bottom,
        .catalog-product-view .product.attribute,
        .catalog-product-view .product.data.items,
        .catalog-product-view .product.data.items > .item.content,
        .product-info-main,
        .product-info-price,
        .product-add-form,
        .product-options-wrapper,
        .product-options-bottom,
        .product.attribute.description,
        .product.attribute.overview,
        .product.data.items,
        .product.data.items > .item.content,
        .product-info-stock-sku,
        .product-reviews-summary,
        .product-social-links {
            background-color: var(--su-bg) !important;
            color: var(--su-text) !important;
            border-color: var(--su-border) !important;
        }

        .page-title-wrapper,
        .page-title-wrapper.product,
        .catalog-product-view .page-title-wrapper,
        .product-info-main .page-title,
        .product-info-main .page-title-wrapper {
            background-color: var(--su-bg) !important;
            color: var(--su-text) !important;
        }

        .page-title,
        .page-title span,
        .product-info-main h1,
        .product-info-main h1 span,
        .product-info-main .price,
        .product-info-price .price,
        .price-box .price,
        .price-wrapper .price {
            color: var(--su-text) !important;
        }

        /* =========================================
           07. KARTY PRODUKTÓW
           ========================================= */

        .products,
        .products.wrapper,
        .products-grid,
        .products-list,
        .products-grid .product-items,
        .products-list .product-items,
        .product-items,
        .product-items .product-item,
        .product-item,
        .product-item-info,
        .product-item-details,
        .product-item-inner,
        .product-item-actions,
        .product-item .product-item-info,
        .product-item .product-item-details,
        .products-grid .product-item-info,
        .products-list .product-item-info,
        .products-grid .product-item-details,
        .products-list .product-item-details,
        .widget-product-grid,
        .widget-product-grid .product-item,
        .widget-product-grid .product-item-info,
        .block.widget .product-item,
        .block.widget .product-item-info,
        .products-related .product-item,
        .products-upsell .product-item,
        .products-crosssell .product-item {
            background-color: var(--su-surface) !important;
            color: var(--su-text) !important;
            border-color: var(--su-border) !important;
        }

        .product-item-info,
        .products-grid .product-item-info,
        .widget-product-grid .product-item-info {
            border: 1px solid var(--su-border) !important;
            border-radius: 10px;
        }

        .product-item-name,
        .product-item-name a,
        .product.name,
        .product.name a,
        .product-item-link,
        .product-item-details .price,
        .product-item .price,
        .product-item .price-box,
        .product-item .price-wrapper {
            color: var(--su-text) !important;
        }

        .product-item-description,
        .product-item .old-price,
        .product-item .price-label,
        .product-item .product-reviews-summary {
            color: var(--su-muted) !important;
        }

        .product-item-info:hover,
        .product-item-info:focus-within {
            background-color: var(--su-surface-3) !important;
            border-color: var(--su-accent) !important;
        }

        /* =========================================
           08. ZDJĘCIA PRODUKTÓW
           ========================================= */

        .product.media,
        .product-image-container,
        .product-image-wrapper,
        .product-item-photo,
        .product-item-photo .product-image-container,
        .product-item-photo .product-image-wrapper,
        .gallery-placeholder,
        .fotorama__stage,
        .fotorama__stage__frame,
        .fotorama__nav__frame {
            background-color: var(--su-surface) !important;
        }

        .product-item-photo {
            border-radius: 8px;
            overflow: hidden;
        }

        /* Nie zmieniaj bitmap produktów ani bannerów. */
        img,
        picture,
        video,
        canvas,
        svg,
        iframe {
            filter: none !important;
        }

        /* =========================================
           08A. LOGO MARKET BY UNILEVER
           ========================================= */

        .page-header .logo,
        .header.content .logo,
        .header-wrapper .logo,
        .header-container .logo,
        .page-header .logo-wrapper,
        .header.content .logo-wrapper,
        .logo-container,
        .logo-wrapper,
        .header-logo,
        .header-logo-wrapper,
        .header-brand,
        .brand-logo {
            background-color: var(--su-surface) !important;
            border-color: var(--su-border) !important;
        }

        .page-header .logo::before,
        .page-header .logo::after,
        .header.content .logo::before,
        .header.content .logo::after,
        .logo-wrapper::before,
        .logo-wrapper::after {
            background-color: transparent !important;
        }

        .page-header .logo img,
        .header.content .logo img,
        .header-logo img,
        .brand-logo img {
            background-color: transparent !important;
            filter: none !important;
            opacity: 1 !important;
        }

        /* =========================================
           08B. NAGŁÓWKI SEKCJI, W TYM HIT
           ========================================= */

        .block-title,
        .block-title strong,
        .block-title span,
        .content-heading,
        .content-heading .title,
        .content-heading h2,
        .content-heading h3,
        .block.widget .block-title,
        .block.widget .block-title strong,
        .block-products-list .block-title,
        .block-products-list .block-title strong,
        .products-grid .block-title,
        .products-grid .block-title strong,
        .pagebuilder-column .block-title,
        .pagebuilder-column .block-title strong,
        .pagebuilder-column h2,
        .pagebuilder-column h3,
        .widget-title,
        .section-title,
        .section-heading,
        .products-heading {
            color: var(--su-text) !important;
        }

        /* Page Builder / slidery — białe sekcje na home. */
        [data-content-type="row"],
        [data-content-type="column"],
        [data-content-type="column-group"],
        [data-content-type="banner"],
        [data-content-type="slide"],
        [data-content-type="slider"],
        .pagebuilder-column,
        .pagebuilder-column-group,
        .pagebuilder-banner-wrapper,
        .pagebuilder-slide-wrapper,
        .pagebuilder-slider,
        .slick-slider,
        .slick-list,
        .slick-track,
        .slick-slide,
        .block.widget,
        .block-static-block,
        .widget.block-static-block {
            background-color: var(--su-bg) !important;
            border-color: var(--su-border) !important;
        }

        [data-content-type="row"] > .pagebuilder-column-group,
        .pagebuilder-column > div {
            background-color: transparent !important;
        }

        .content-heading,
        .block.widget .block-title,
        .block-products-list .block-title,
        .section-heading,
        .products-heading {
            background-color: transparent !important;
            border-color: var(--su-border) !important;
        }

        .content-heading .title,
        .block-title strong,
        .section-title {
            font-weight: 700;
        }

        /* Kontrast nagłówków sekcji, w tym HIT / NOWOŚCI (NineBits slider) */
        .block-title,
        .block-title strong,
        .block-title span,
        .content-heading .title,
        .widget-title,
        .section-title,
        .products-heading,
        .primary-title,
        .primary-title *,
        .slider-brand-title,
        .slider-brand-title *,
        .slider-brand-title-text,
        .slider-see-more,
        a.slider-see-more,
        [class*="slider-"][class*="title"],
        [class*="slider-"][class*="title"] *,
        .title-footer,
        .owl-title,
        .owl-title * {
            color: var(--su-text) !important;
            -webkit-text-fill-color: var(--su-text) !important;
        }

        .slider-see-more,
        a.slider-see-more {
            color: var(--su-link) !important;
            -webkit-text-fill-color: var(--su-link) !important;
        }

        /* =========================================
           09. KATEGORIE I FILTRY
           ========================================= */

        .category-view,
        .category-description,
        .category-image,
        .sidebar,
        .sidebar-main,
        .sidebar-additional,
        .block.filter,
        .filter,
        .filter-options,
        .filter-options-content,
        .filter-options-title,
        .filter-current,
        .filter-actions,
        .toolbar,
        .toolbar-products,
        .sorter,
        .limiter,
        .pages,
        .pages-items {
            background-color: var(--su-bg) !important;
            color: var(--su-text) !important;
            border-color: var(--su-border) !important;
        }

        .filter-options-content,
        .filter-current,
        .toolbar-products {
            background-color: var(--su-surface) !important;
        }

        .filter-options-title,
        .filter-options-content a,
        .sorter-label,
        .limiter .label,
        .toolbar .label {
            color: var(--su-text) !important;
        }

        /* =========================================
           10. TEKSTY
           ========================================= */

        h1,
        h2,
        h3,
        h4,
        h5,
        h6,
        p,
        label,
        legend,
        .block-title,
        .block-content,
        .product-item-name,
        .product.name,
        .product.attribute.description,
        .product.attribute.overview,
        .price,
        .price-box,
        .price-label,
        .field .label,
        .fieldset .legend,
        .table-wrapper th,
        .table-wrapper td {
            color: var(--su-text) !important;
        }

        .note,
        .field .note,
        .additional,
        .secondary,
        .product-item-description,
        .old-price .price {
            color: var(--su-muted) !important;
            -webkit-text-fill-color: var(--su-muted) !important;
        }

        /* Meta / etykiety produktu (SKU, Hit, data, Cena hit) — nie mogą zostać #333 */
        .product-info-stock-sku,
        .product-info-stock-sku *,
        .product.attribute,
        .product.attribute *:not(img),
        .product-info-main .sku,
        .product-info-main .sku *,
        .product-info-main .product-info-main-extra,
        .product-info-main .product.attribute.sku,
        .product-info-main .product.attribute.overview,
        .catalog-product-view .product-info-main span,
        .catalog-product-view .product-info-main p,
        .catalog-product-view .product-info-main label,
        .catalog-product-view .product-info-main .value,
        .catalog-product-view .product-info-main .type,
        .price-label,
        .price-box .price-label,
        .product-info-price .price-label,
        .special-price .price-label,
        .old-price .price-label,
        .minimal-price-link,
        .tax.weee,
        .availability,
        .stock.available,
        .stock.unavailable,
        .product-reviews-summary,
        .product-reviews-summary *,
        .rating-summary,
        .toolbar-amount,
        .modes-label,
        .sorter-label,
        .limiter .label,
        .filter-options-title,
        .filter-label,
        .field .label,
        .fieldset .legend,
        .abs-visually-hidden-desktop-s,
        .floating-bar__text,
        .floating-bar__text * {
            color: var(--su-caption) !important;
            -webkit-text-fill-color: var(--su-caption) !important;
        }

        .product-info-main .page-title,
        .product-info-main .page-title span,
        .product-info-price .price,
        .product-info-main .price,
        .price-box .price {
            color: var(--su-text) !important;
            -webkit-text-fill-color: var(--su-text) !important;
        }

        a:not(.action.primary):not(.action.secondary) {
            color: var(--su-link);
        }

        a:focus-visible {
            outline: 2px solid var(--su-accent);
            outline-offset: 2px;
        }

        /* =========================================
           11. FORMULARZE
           ========================================= */

        input:not([type="checkbox"]):not([type="radio"]):not([type="hidden"]),
        textarea,
        select {
            background-color: var(--su-surface-2) !important;
            color: var(--su-text) !important;
            border-color: var(--su-border) !important;
            caret-color: var(--su-accent);
        }

        input::placeholder,
        textarea::placeholder {
            color: var(--su-muted) !important;
            opacity: 0.85;
        }

        input:focus,
        textarea:focus,
        select:focus {
            border-color: var(--su-accent) !important;
            outline-color: var(--su-accent) !important;
        }

        input[type="checkbox"],
        input[type="radio"] {
            accent-color: var(--su-accent);
        }

        input:disabled,
        textarea:disabled,
        select:disabled,
        button:disabled {
            opacity: 0.6;
        }

        /* =========================================
           12. PRZYCISKI
           ========================================= */

        /* Primary i dodawanie do koszyka, w tym DODAJ HIT */
        .action.primary,
        button.action.primary,
        .actions-toolbar .primary .action,
        button.action.tocart,
        .action.tocart,
        button.tocart,
        .tocart,
        .products-grid .action.tocart,
        .products-list .action.tocart,
        .product-item-actions .action.tocart,
        .product-item .actions-primary .action {
            background-color: #17618F !important;
            border-color: #287BAA !important;
            color: #FFFFFF !important;
        }

        /* Magento często nadaje osobny kolor tekstowi span */
        .action.primary span,
        button.action.primary span,
        .action.tocart span,
        button.action.tocart span,
        .tocart span,
        .product-item-actions .action.tocart span,
        .product-item .actions-primary .action span {
            color: #FFFFFF !important;
            -webkit-text-fill-color: #FFFFFF !important;
        }

        .action.primary:not(:disabled):active,
        .action.tocart:not(:disabled):active,
        button.tocart:not(:disabled):active {
            background-color: #125477 !important;
        }

        .action.tocart:not(:disabled):hover,
        button.action.tocart:not(:disabled):hover {
            background-color: #1B709F !important;
            border-color: #55B9F3 !important;
        }

        .action.secondary,
        button.action.secondary {
            background-color: var(--su-surface-2);
            color: var(--su-text);
            border-color: var(--su-border);
        }

        /* =========================================
           13. KOSZYK
           ========================================= */

        .cart-container,
        .cart-summary,
        .cart.table-wrapper,
        .cart.table-wrapper table,
        .cart.item,
        .cart.item .product-item-details,
        .minicart-wrapper .block-minicart,
        .block-minicart,
        .totals,
        .totals .amount,
        .totals .mark {
            background-color: var(--su-surface) !important;
            color: var(--su-text) !important;
            border-color: var(--su-border) !important;
        }

        .cart-summary .title,
        .cart-summary .block-title,
        .cart.item .product-item-name,
        .cart.item .price,
        .cart.item .subtotal {
            color: var(--su-text) !important;
        }

        /* =========================================
           14. KOMUNIKATY
           ========================================= */

        .message.success {
            background-color: #113B2B !important;
            color: #A6F1CE !important;
            border-color: #246E50 !important;
        }

        .message.error,
        .message.warning {
            background-color: #44242A !important;
            color: #FFD0D3 !important;
            border-color: #87434B !important;
        }

        .message.info,
        .message.notice {
            background-color: #18364B !important;
            color: #C3E9FF !important;
            border-color: #326786 !important;
        }

        /* =========================================
           15. MODALE I COOKIES
           ========================================= */

        .modal-popup .modal-inner-wrap,
        .modal-slide .modal-inner-wrap,
        .modal-popup .modal-content,
        .modal-popup .modal-header,
        .modal-popup .modal-footer,
        .amgdprcookie-modal-container .modal-inner-wrap,
        .amgdprcookie-modal-container .modal-content,
        .amgdprcookie-modal-container .modal-header,
        .amgdprcookie-modal-container .modal-footer {
            background-color: var(--su-surface) !important;
            color: var(--su-text) !important;
        }

        .amgdprcookie-modal-container label,
        .amgdprcookie-modal-container p,
        .amgdprcookie-modal-container span {
            color: var(--su-text) !important;
        }

        #m-cookienotice,
        .m-cookienotice,
        #action-custom-css {
            background-color: var(--su-surface) !important;
            color: var(--su-text) !important;
        }

        #m-cookienotice p,
        #m-cookienotice span,
        .m-cookienotice p,
        .m-cookienotice span {
            color: var(--su-text) !important;
        }

        /* =========================================
           16. CAPTCHA I MEDIA
           ========================================= */

        .grecaptcha-badge,
        .g-recaptcha,
        iframe[src*="recaptcha"],
        iframe[src*="google.com/recaptcha"] {
            filter: none !important;
        }

        /* =========================================
           17. ZAZNACZENIE
           ========================================= */

        ::selection {
            background-color: #246C96;
            color: #FFFFFF;
        }

"""

    private const val CIEMNY_MOTYW_B = """
        /* =========================================
           DARK V5: MOBILNE MENU MAGENTO (hamburger)
           ========================================= */

        /* Luma + NineBits sm-megamenu: .navigation-mobile w .nav-mobile-container */
        .nav-sections,
        .sections.nav-sections,
        .nav-sections-item-content,
        .nav-sections-item-content > .navigation,
        .nav-sections-items,
        .nav-sections-item-title,
        .navigation,
        .navigation > ul,
        .navigation .level0,
        .navigation .level0 > .submenu,
        .navigation .submenu,
        .navigation .submenu li,
        .navigation .submenu a,
        .nav-sections .header.links,
        .nav-sections .header.links li,
        .nav-sections .switcher,
        .nav-sections .switcher-options,
        .nav-sections .switcher-dropdown,
        body.nav-before-open .nav-sections,
        body.nav-open .nav-sections,
        body.nav-before-open .navigation,
        body.nav-open .navigation,
        .nav-sections .navigation,
        .nav-sections .navigation ul,
        .nav-sections .navigation li,
        .section-item-content.nav-sections-item-content,
        .nav-sections .navbar,
        .nav-sections .nav,
        .ammenu-nav,
        .ammenu-main-container,
        .ammenu-wrap,
        .mmc-navigation,
        .navigation-wrapper,
        [id="store.menu"],
        #store.menu,
        .sections.nav-sections::before,
        .nav-sections::before,
        .nav-sections::after,
        .navigation-mobile,
        nav.navigation-mobile,
        .nav-mobile-container,
        .nav-mobile-container.sidebar-type,
        .sidebar-type .navigation-mobile,
        .nav-mobile-container .navigation-mobile,
        .nav-mobile-container ul,
        .nav-mobile-container li,
        .nav-mobile-container a,
        .nav-mobile-container .submenu,
        .navigation-mobile ul,
        .navigation-mobile li,
        .navigation-mobile a,
        .navigation-mobile .submenu,
        .navigation.sm-megamenu2,
        .sm-megamenu2,
        .sidebar-nav,
        .button-mobile.sidebar-nav.active + .nav-mobile-container,
        .button-mobile.sidebar-nav.active ~ .nav-mobile-container {
            background: #151D29 !important;
            background-color: #151D29 !important;
            background-image: none !important;
            color: #EDF3FA !important;
            border-color: #344357 !important;
        }

        body.nav-open .nav-sections *,
        body.nav-before-open .nav-sections *,
        .nav-mobile-container *,
        .navigation-mobile * {
            color: #EDF3FA !important;
            border-color: #344357 !important;
        }

        body.nav-open .nav-sections img,
        body.nav-open .nav-sections svg,
        body.nav-before-open .nav-sections img,
        body.nav-before-open .nav-sections svg,
        .nav-mobile-container img,
        .nav-mobile-container svg,
        .navigation-mobile img,
        .navigation-mobile svg {
            color: inherit !important;
            -webkit-text-fill-color: initial !important;
        }

        body.nav-open .nav-sections a,
        body.nav-open .nav-sections span,
        body.nav-open .nav-sections strong,
        body.nav-open .nav-sections li,
        body.nav-open .nav-sections .ui-menu-icon::after,
        body.nav-open .navigation .ui-menu-icon::after,
        .nav-mobile-container a,
        .nav-mobile-container span,
        .nav-mobile-container strong,
        .nav-mobile-container li,
        .navigation-mobile a,
        .navigation-mobile span,
        .navigation-mobile strong,
        .navigation-mobile li {
            color: #EDF3FA !important;
            -webkit-text-fill-color: #EDF3FA !important;
        }

        /* Pasek „Kategorie i filtry” (biały pasek pod search). */
        .block-collapsible-nav,
        .block.filter,
        .filter-title,
        .filter-subtitle,
        .filter-options,
        .filter-options-title,
        .filter-options-content,
        .filter-current,
        .toolbar,
        .toolbar-products,
        .toolbar-amount,
        .modes,
        .sorter,
        .pages,
        .block-title.filter-title,
        [data-role="title"].filter-title,
        .sidebar.sidebar-main,
        .sidebar-main .block.filter {
            background-color: #151D29 !important;
            color: #EDF3FA !important;
            border-color: #344357 !important;
        }

        .filter-title strong,
        .filter-options-title,
        .toolbar-amount,
        .sorter-label,
        .modes-label {
            color: #EDF3FA !important;
        }

        .nav-sections-item-title.active,
        .nav-sections-item-title[aria-selected="true"],
        .navigation .level0.active,
        .navigation .level0.has-active,
        .navigation .submenu li:hover {
            background: #1B2635 !important;
            color: #FFFFFF !important;
        }

        .nav-sections a,
        .nav-sections a:visited,
        .navigation a,
        .navigation a:visited,
        .navigation .level0 > a,
        .navigation .submenu a,
        .nav-sections-item-title a,
        .nav-sections .header.links a {
            color: #EDF3FA !important;
            -webkit-text-fill-color: #EDF3FA !important;
        }

        .nav-sections a:hover,
        .navigation a:hover,
        .navigation .active > a {
            color: #83CDFF !important;
            -webkit-text-fill-color: #83CDFF !important;
        }

        .nav-sections a::before,
        .nav-sections a::after,
        .navigation a::before,
        .navigation a::after,
        .navigation .level0 > a::before,
        .navigation .level0 > a::after {
            color: #EDF3FA !important;
        }

        body.nav-open,
        body.nav-open .page-wrapper,
        body.nav-open .nav-sections,
        body.nav-open .navigation,
        body.nav-open .nav-sections-item-content,
        body.nav-open .nav-sections-items {
            background-color: #151D29 !important;
        }

        body.nav-open .nav-sections-item-title,
        body.nav-open .nav-sections-item-content,
        body.nav-open .navigation li {
            background-color: #151D29 !important;
            color: #EDF3FA !important;
        }

        .nav-toggle,
        .nav-toggle::before,
        .nav-toggle::after,
        .nav-sections .action.close,
        .nav-sections .action.close::before {
            color: #EDF3FA !important;
        }

        /* =========================================
           DARK V3: IKONY HEADERA
           ========================================= */

        .page-header .action,
        .page-header .action::before,
        .page-header .action::after,
        .header.content .action,
        .header.content .action::before,
        .header.content .action::after,
        .minicart-wrapper .action.showcart,
        .minicart-wrapper .action.showcart::before,
        .minicart-wrapper .action.showcart::after,
        .customer-welcome .action,
        .customer-welcome .action::before,
        .customer-welcome .action::after,
        .customer-name,
        .customer-name::before,
        .customer-name::after {
            color: #EDF3FA !important;
        }

        .page-header .action svg,
        .header.content .action svg,
        .minicart-wrapper .action.showcart svg,
        .customer-welcome svg {
            color: #EDF3FA !important;
            fill: currentColor !important;
        }

        .page-header .action svg path,
        .header.content .action svg path,
        .minicart-wrapper .action.showcart svg path,
        .customer-welcome svg path {
            stroke: currentColor !important;
        }

        /* Bitmapowe / font-ikony — rozjaśnij bez ruszania badge. */
        .minicart-wrapper .action.showcart::before,
        .customer-welcome .action.switch::before,
        .header.links > li > a::before {
            filter: invert(1) brightness(1.15) !important;
        }

        .minicart-wrapper .counter.qty {
            background-color: #D93648 !important;
            color: #FFFFFF !important;
        }

        .minicart-wrapper .counter.qty .counter-number {
            color: #FFFFFF !important;
        }

        /* =========================================
           DARK V4: KONTENER LOGO MARKET
           ========================================= */

        .page-header .logo,
        .header.content .logo,
        .header-logo,
        .header-brand,
        .logo-wrapper,
        .logo-container,
        .brand-logo {
            background: #151D29 !important;
            background-color: #151D29 !important;
            border-color: #344357 !important;
        }

        /*
         * Logo Market: domyślnie czarny napis na bieli → invert.
         * Sezonowe / już jasne na ciemnym (data-su-logo-light) → bez invert,
         * żeby nie psuć białego „Market” i ozdób.
         */
        .page-header .logo img,
        .header.content .logo img,
        .header-logo img,
        .brand-logo img,
        a.logo img {
            background-color: transparent !important;
            mix-blend-mode: normal !important;
            filter: invert(1) hue-rotate(180deg) !important;
        }
        .page-header .logo img[data-su-logo-light="1"],
        .header.content .logo img[data-su-logo-light="1"],
        .header-logo img[data-su-logo-light="1"],
        .brand-logo img[data-su-logo-light="1"],
        a.logo img[data-su-logo-light="1"] {
            filter: none !important;
        }

        /* =========================================
           DARK V5: KARTY I ZDJĘCIA PRODUKTÓW
           ========================================= */

        .products-grid .product-item,
        .products-grid .product-item-info,
        .products-grid .product-item-details,
        .products-grid .product-item-photo,
        .products-grid .product-image-container,
        .products-grid .product-image-wrapper,
        .products-list .product-item,
        .products-list .product-item-info,
        .products-list .product-item-photo,
        .products-list .product-image-container,
        .products-list .product-image-wrapper,
        .block-products-list .product-item,
        .block-products-list .product-item-info,
        .block-products-list .product-image-wrapper,
        .widget-product-grid .product-item,
        .widget-product-grid .product-item-info,
        .widget-product-grid .product-item-photo,
        .widget-product-grid .product-image-container,
        .widget-product-grid .product-image-wrapper,
        .products-related .product-item,
        .products-upsell .product-item,
        .products-related .product-item-info,
        .products-upsell .product-item-info,
        .product-item-info,
        .product-item-photo,
        .product-image-container,
        .product-image-wrapper,
        .gallery-placeholder {
            background-color: #151D29 !important;
            background-image: none !important;
            border-color: #344357 !important;
            isolation: isolate;
        }

        /*
         * Ramka packshotu (dark gadget card / glass rim):
         * radial „studnia”, hairline + inset highlight, drop-shadow na cutoucie.
         */
        .products-grid .product-item-photo,
        .products-list .product-item-photo,
        .widget-product-grid .product-item-photo,
        .block-products-list .product-item-photo,
        .products-related .product-item-photo,
        .products-upsell .product-item-photo,
        .product-item-photo,
        .product-image-wrapper,
        .product-image-container,
        .gallery-placeholder,
        .product.media .gallery-placeholder,
        .fotorama__stage__frame {
            border-radius: 16px !important;
            border: 1px solid rgba(255, 255, 255, 0.12) !important;
            background:
                radial-gradient(ellipse 80% 70% at 50% 42%, #243044 0%, #151D29 62%, #0E1420 100%) !important;
            background-color: #151D29 !important;
            box-shadow:
                inset 0 1px 0 rgba(255, 255, 255, 0.10),
                inset 0 -1px 0 rgba(0, 0, 0, 0.35),
                0 14px 32px -18px rgba(0, 0, 0, 0.75) !important;
            overflow: hidden !important;
            padding: 10px 8px !important;
        }

        .products-grid img.product-image-photo,
        .products-list img.product-image-photo,
        .block-products-list img.product-image-photo,
        .widget-product-grid img.product-image-photo,
        .products-related img.product-image-photo,
        .products-upsell img.product-image-photo,
        .product-item-photo img,
        img.product-image-photo,
        .product.media img,
        .fotorama__stage__frame img,
        .gallery-placeholder img {
            filter: drop-shadow(0 10px 18px rgba(0, 0, 0, 0.55)) !important;
            mix-blend-mode: normal !important;
            background-color: transparent !important;
            background-image: none !important;
            border-radius: 8px !important;
            object-fit: contain !important;
        }

        .product-item-info:hover .product-item-photo,
        .product-item-info:focus-within .product-item-photo {
            border-color: rgba(154, 216, 255, 0.35) !important;
            box-shadow:
                inset 0 1px 0 rgba(255, 255, 255, 0.14),
                0 18px 40px -18px rgba(0, 0, 0, 0.85),
                0 0 28px -10px rgba(154, 216, 255, 0.28) !important;
        }

        /* Page Builder: białe panele / plakaty z inline background. */
        [data-content-type="banner"],
        [data-content-type="slide"],
        [data-content-type="slider"],
        [data-content-type="row"],
        [data-content-type="column"],
        [data-content-type="column-group"],
        .pagebuilder-banner-wrapper,
        .pagebuilder-slide-wrapper,
        .pagebuilder-poster-overlay,
        .pagebuilder-overlay,
        .slick-slide,
        .slick-list {
            background-color: #151D29 !important;
            border-color: #344357 !important;
        }

        [data-background-color="#ffffff"],
        [data-background-color="#FFFFFF"],
        [data-background-color="#fff"],
        [data-background-color="#FFF"],
        [data-background-color="white"],
        [style*="background-color:#fff"],
        [style*="background-color: #fff"],
        [style*="background-color:#FFF"],
        [style*="background-color: #FFF"],
        [style*="background-color:#ffffff"],
        [style*="background-color: #ffffff"],
        [style*="background-color:rgb(255"],
        [style*="background-color: rgb(255"],
        [style*="background:#fff"],
        [style*="background: #fff"],
        [style*="background:#ffffff"],
        [style*="background: #ffffff"] {
            background-color: #151D29 !important;
            background-image: none !important;
        }

        /* =========================================
           DARK V6: HEADER-MENU / FOOTER / KARTY
           Skan CDP: .header-menu, .page-footer (#e8eaf9),
           .item-inner, .submenu-wrap, .action.towishlist
           ========================================= */

        .header-menu,
        .header-menu .navigation,
        .header-menu ul,
        .header-menu li,
        .header-menu a,
        .header-menu .submenu-wrap,
        .submenu-wrap,
        .header.content .header-menu,
        .page-header .header-menu {
            background: #151D29 !important;
            background-color: #151D29 !important;
            background-image: none !important;
            color: #EDF3FA !important;
            border-color: #344357 !important;
        }

        .page-footer,
        footer.page-footer,
        .page-footer .footer,
        .footer.footer-2,
        .footer-2,
        .footer-top,
        .footer-bottom,
        .footer-middle,
        .footer-container,
        .footer-content,
        .page-footer .block,
        .page-footer .content,
        .page-footer .container,
        .page-footer .section,
        .copyright,
        .footer-copyright {
            background: #0B1018 !important;
            background-color: #0B1018 !important;
            background-image: none !important;
            color: #EDF3FA !important;
            border-color: #344357 !important;
        }

        .page-footer a,
        .footer a,
        .page-footer p,
        .footer p,
        .page-footer span,
        .footer span,
        .page-footer li,
        .footer li,
        .copyright,
        .footer-copyright {
            color: #B8C5D6 !important;
        }

        .item-inner,
        .product-item .item-inner,
        .owl-item .item-inner,
        .products-grid .item-inner,
        .block-products-list .item-inner {
            background: #151D29 !important;
            background-color: #151D29 !important;
            background-image: none !important;
            color: #EDF3FA !important;
            border-color: #344357 !important;
        }

        .action.towishlist,
        a.action.towishlist,
        .product-item .action.towishlist,
        .product-item-actions .towishlist {
            background: #1B2635 !important;
            background-color: #1B2635 !important;
            color: #EDF3FA !important;
            border-color: #344357 !important;
        }

        .slider-banner-product,
        .slider-banner,
        .owl-carousel,
        .owl-stage-outer,
        .owl-stage,
        .owl-item,
        .lazyload-container {
            background-color: transparent !important;
        }

        .catalog-product-view .product.media,
        .catalog-product-view .gallery-placeholder,
        .catalog-product-view .fotorama__stage,
        .catalog-product-view .fotorama__stage__frame,
        .catalog-product-view .product-image-container,
        .catalog-product-view .product-image-wrapper {
            background-color: var(--su-surface) !important;
            background-image: none !important;
        }

        /* =========================================
           DARK V7: CZYTELNOŚĆ TEKSTU / IKON
           ========================================= */

        .primary-title,
        .slider-brand-title,
        .slider-brand-title-text,
        .slider-brand-title--center,
        .slider-brand-title--no-more {
            background-color: transparent !important;
            color: var(--su-text) !important;
            -webkit-text-fill-color: var(--su-text) !important;
        }

        .breadcrumbs,
        .breadcrumbs .items,
        .breadcrumbs .item,
        .breadcrumbs .item a,
        .breadcrumbs .item strong,
        .breadcrumbs a,
        .breadcrumbs span {
            color: var(--su-muted) !important;
            -webkit-text-fill-color: var(--su-muted) !important;
        }

        .breadcrumbs a {
            color: var(--su-link) !important;
            -webkit-text-fill-color: var(--su-link) !important;
        }

        .breadcrumbs strong,
        .breadcrumbs .item:last-child,
        .breadcrumbs .item:last-child strong {
            color: var(--su-caption) !important;
            -webkit-text-fill-color: var(--su-caption) !important;
        }

        .page-footer a,
        .footer a,
        .page-footer p,
        .footer p,
        .page-footer span,
        .footer span,
        .page-footer li,
        .footer li,
        .copyright,
        .footer-copyright,
        .title-footer {
            color: var(--su-muted) !important;
            -webkit-text-fill-color: var(--su-muted) !important;
        }

        .title-footer {
            color: var(--su-text) !important;
            -webkit-text-fill-color: var(--su-text) !important;
        }

        .page-header .action,
        .page-header .action::before,
        .page-header .action::after,
        .header.content .action,
        .header.content .action::before,
        .minicart-wrapper .action.showcart,
        .minicart-wrapper .action.showcart::before,
        .customer-welcome .action,
        .customer-welcome .action::before,
        .nav-toggle,
        .nav-toggle::before,
        .button-mobile.sidebar-nav,
        .button-mobile.sidebar-nav::before {
            color: var(--su-icon) !important;
        }

        /* Font-awesome / ikony bitmapowe w headerze */
        .page-header .fa,
        .header.content .fa,
        .minicart-wrapper .fa,
        .customer-welcome .fa,
        .header-middle .fa,
        .cart-header-container .fa {
            color: var(--su-icon) !important;
        }

        input::placeholder,
        textarea::placeholder,
        #search::placeholder,
        input[name="q"]::placeholder {
            color: var(--su-muted) !important;
            opacity: 1 !important;
            -webkit-text-fill-color: var(--su-muted) !important;
        }

        .cart-block-information,
        .message.notice,
        .message.warning {
            color: var(--su-danger-text) !important;
            -webkit-text-fill-color: var(--su-danger-text) !important;
        }
    `;

    function wymusCiemneTlo(el) {
        if (!el || !el.style) return;
        try {
            // Shorthand background — Magento często ma background:#fff !important
            el.style.setProperty('background', SU_SURFACE, 'important');
            el.style.setProperty('background-color', SU_SURFACE, 'important');
            el.style.setProperty('background-image', 'none', 'important');
            el.style.setProperty('color', SU_TEXT, 'important');
            el.style.setProperty('-webkit-text-fill-color', SU_TEXT, 'important');
        } catch (e) {}
    }

    function parseRgbKolor(s) {
        if (!s) return null;
        s = String(s).replace(/\s/g, '');
        var m = s.match(/^rgba?\((\d+),(\d+),(\d+)(?:,([0-9.]+))?\)/i);
        if (!m) return null;
        return { r: +m[1], g: +m[2], b: +m[3], a: m[4] === undefined ? 1 : +m[4] };
    }

    function luminancjaKoloru(c) {
        if (!c || c.a < 0.08) return null;
        function f(v) {
            v = v / 255;
            return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
        }
        return 0.2126 * f(c.r) + 0.7152 * f(c.g) + 0.0722 * f(c.b);
    }

    function tloEfektywne(el) {
        var n = el;
        for (var i = 0; i < 12 && n; i++) {
            try {
                var bg = parseRgbKolor(window.getComputedStyle(n).backgroundColor);
                if (bg && bg.a >= 0.45) return bg;
            } catch (eBg) {}
            n = n.parentElement;
        }
        try {
            return parseRgbKolor(window.getComputedStyle(document.body).backgroundColor) ||
                { r: 11, g: 16, b: 24, a: 1 };
        } catch (eB) {
            return { r: 11, g: 16, b: 24, a: 1 };
        }
    }

    function wymusJasnyTekst(el, kolor) {
        if (!el || !el.style) return;
        var c = kolor || SU_TEXT;
        try {
            el.style.setProperty('color', c, 'important');
            el.style.setProperty('-webkit-text-fill-color', c, 'important');
        } catch (eT) {}
    }

    function naprawNaglowkiSekcji() {
        var nodes = document.querySelectorAll(
            '.primary-title, .slider-brand-title, .slider-brand-title-text, .slider-see-more, a.slider-see-more, [class*="slider-"][class*="title"], .title-footer, .owl-title, .content-heading, .content-heading .title, .block-title, .block-title strong'
        );
        for (var i = 0; i < nodes.length; i++) {
            var el = nodes[i];
            var isLink = el.tagName === 'A' ||
                (el.classList && (el.classList.contains('slider-see-more') || el.className.indexOf('see-more') >= 0));
            wymusJasnyTekst(el, isLink ? SU_LINK : SU_TEXT);
        }
    }

    /**
     * Magento / motyw często zostawia color:#222 / #333 na ciemnym tle.
     * Skan widocznych węzłów tekstowych — bez ruszania IMG/SVG packshotów.
     */
    function naprawCiemnyTekst() {
        var skip = {
            IMG: 1, PICTURE: 1, VIDEO: 1, CANVAS: 1, SVG: 1, PATH: 1, IFRAME: 1,
            SCRIPT: 1, STYLE: 1, LINK: 1, META: 1, BR: 1, SOURCE: 1, NOSCRIPT: 1
        };
        var tagsOk = {
            A: 1, SPAN: 1, STRONG: 1, B: 1, EM: 1, P: 1, H1: 1, H2: 1, H3: 1, H4: 1, H5: 1, H6: 1,
            LABEL: 1, LI: 1, TD: 1, TH: 1, DIV: 1, BUTTON: 1, LEGEND: 1, SMALL: 1, TIME: 1, I: 1, EM: 1
        };
        var all = document.querySelectorAll('body *');
        var vh = window.innerHeight || 800;
        for (var i = 0; i < all.length; i++) {
            var el = all[i];
            if (skip[el.tagName] || !tagsOk[el.tagName]) continue;
            var r;
            try { r = el.getBoundingClientRect(); } catch (eR) { continue; }
            if (!r || r.width < 2 || r.height < 2) continue;
            // Naprawiaj też poza viewportem (HIT/NOWOŚCI niżej na home) — bez limitu top
            if (r.height > 220) continue;
            var st;
            try { st = window.getComputedStyle(el); } catch (eS) { continue; }
            if (!st || st.display === 'none' || st.visibility === 'hidden') continue;
            if (Number(st.opacity) < 0.12) continue;
            var fg = parseRgbKolor(st.webkitTextFillColor && st.webkitTextFillColor !== 'rgba(0, 0, 0, 0)'
                ? st.webkitTextFillColor : st.color);
            if (!fg) fg = parseRgbKolor(st.color);
            if (!fg) continue;
            // Zostaw kolorowe akcenty (czerwone alerty, zielone statusy) — tylko szary/czarny tekst.
            var maxc = fg.r > fg.g ? (fg.r > fg.b ? fg.r : fg.b) : (fg.g > fg.b ? fg.g : fg.b);
            var minc = fg.r < fg.g ? (fg.r < fg.b ? fg.r : fg.b) : (fg.g < fg.b ? fg.g : fg.b);
            if ((maxc - minc) > 40) continue;
            var bg = tloEfektywne(el);
            var Lf = luminancjaKoloru(fg);
            var Lb = luminancjaKoloru(bg);
            if (Lf == null || Lb == null) continue;
            var darkOnDark = Lf < 0.42 && Lb < 0.42;
            var L1 = Lf > Lb ? Lf : Lb;
            var L2 = Lf > Lb ? Lb : Lf;
            var ratio = (L1 + 0.05) / (L2 + 0.05);
            if (!darkOnDark && ratio >= 3.0) continue;
            var isLink = el.tagName === 'A' ||
                (el.classList && el.classList.contains('slider-see-more'));
            wymusJasnyTekst(el, isLink ? SU_LINK : SU_TEXT);
        }
    }

    function jestBialeTlo(el) {
        try {
            var bg = (window.getComputedStyle(el).backgroundColor || '').replace(/\s/g, '');
            var m = bg.match(/^rgba?\((\d+),(\d+),(\d+)(?:,([0-9.]+))?\)/i);
            if (!m) return false;
            var r = +m[1], g = +m[2], b = +m[3];
            var a = m[4] === undefined ? 1 : +m[4];
            if (a < 0.25) return false;
            var L = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255;
            // pure white + near-white Magento (np. footer #e8eaf9)
            return L >= 0.78 || (r >= 220 && g >= 220 && b >= 220);
        } catch (e2) {
            return false;
        }
    }

    function naprawMenuDrawer() {
        var roots = document.querySelectorAll(
            '.nav-sections, .sections.nav-sections, [id="store.menu"], .ammenu-nav, .ammenu-main-container, .navigation-mobile, .nav-mobile-container, .nav-mobile-container.sidebar-type, .sm-megamenu2, .header-menu, .page-footer, .footer, .footer-2'
        );
        for (var i = 0; i < roots.length; i++) {
            var root = roots[i];
            wymusCiemneTlo(root);
            var kids = root.querySelectorAll(
                'ul, li, a, .submenu, .submenu-wrap, .navigation, .nav-sections-item-content, .nav-sections-item-title, .header.links, .navbar, .nav, div, section, footer, .block, .container'
            );
            for (var j = 0; j < kids.length; j++) {
                wymusCiemneTlo(kids[j]);
            }
        }
    }

    function naprawBialePanele() {
        var skip = {
            IMG: 1, PICTURE: 1, VIDEO: 1, CANVAS: 1, SVG: 1, IFRAME: 1,
            SCRIPT: 1, STYLE: 1, LINK: 1, META: 1, BR: 1, PATH: 1, SOURCE: 1
        };
        // 1) Znane hotspoty Magento / Page Builder
        var hot = document.querySelectorAll(
            '.header-menu, .submenu-wrap, .page-footer, .footer, .footer-2, .item-inner, .action.towishlist, [data-content-type="row"], [data-content-type="column"], [data-content-type="banner"], [data-content-type="slide"], .pagebuilder-column, .pagebuilder-banner-wrapper, .product-image-wrapper, .product-image-container, .product-item-photo, .product-item-info, .product-item, .gallery-placeholder, .fotorama__stage, .fotorama__stage__frame'
        );
        for (var h = 0; h < hot.length; h++) {
            if (jestBialeTlo(hot[h])) wymusCiemneTlo(hot[h]);
        }
        // 2) Pełny skan DOM — każde nieprzezroczyste jasne tło CSS
        var all = document.querySelectorAll('body *');
        for (var i = 0; i < all.length; i++) {
            var el = all[i];
            if (skip[el.tagName]) continue;
            if (!jestBialeTlo(el)) continue;
            wymusCiemneTlo(el);
        }
    }

    function odswiezMotyw() {
        naprawMenuDrawer();
        naprawBialePanele();
        naprawNaglowkiSekcji();
        naprawCiemnyTekst();
        try { oznaczLogoMarket(); } catch (eLogo) {}
    }

    window.__sklepUnileverDarkRefresh = odswiezMotyw;

    /** Logo Market / banery / header — NIGDY nie flood-fill (zjada białe litery). */
    function czyPominPackshot(img) {
        if (!img) return true;
        if (img.getAttribute('data-su-nobg') === 'logo' ||
            img.getAttribute('data-su-nobg') === 'skip-logo') return true;
        if (img.closest && img.closest(
            'a.logo, .logo, .page-header, .header.content, .header-wrapper,' +
            ' .header-logo, .brand-logo, .logo-wrapper, .logo-container,' +
            ' [data-content-type="banner"], [data-content-type="slide"],' +
            ' .pagebuilder-banner-wrapper, .pagebuilder-slider, .home-slider,' +
            ' .hero, .promo-banner, .top-banner'
        )) return true;
        var meta = ((img.getAttribute('src') || '') + ' ' +
            (img.getAttribute('alt') || '') + ' ' +
            (img.className || '')).toLowerCase();
        if (/logo|market|unilever|brand|banner|slider|hero/.test(meta)) return true;
        var nw0 = img.naturalWidth || 0, nh0 = img.naturalHeight || 0;
        // Szerokie banery (logo Market ≈ prostokąt), nie packshoty 1:1
        if (nw0 > 80 && nh0 > 0 && (nw0 / nh0) >= 2.0) return true;
        try {
            var r = img.getBoundingClientRect();
            // Lewy górny róg headera
            if (r.top < 160 && r.left < 280 && r.width > 40) return true;
        } catch (eR) {}
        return false;
    }

    /** Wykryj logo już jasne-na-ciemnym (bez invert) vs czarne-na-bieli. */
    function oznaczLogoMarket() {
        var imgs = document.querySelectorAll(
            'a.logo img, .page-header .logo img, .header.content .logo img, .header-logo img, .brand-logo img'
        );
        for (var i = 0; i < imgs.length; i++) {
            var im = imgs[i];
            im.setAttribute('data-su-nobg', 'logo');
            if (im.getAttribute('data-su-logo-checked') === '1') continue;
            if (!im.complete || !(im.naturalWidth > 0)) continue;
            im.setAttribute('data-su-logo-checked', '1');
            try {
                var cw = Math.min(64, im.naturalWidth);
"""

    private const val CIEMNY_MOTYW_C = """
                var ch = Math.min(32, im.naturalHeight);
                var c = document.createElement('canvas');
                c.width = cw; c.height = ch;
                var cx = c.getContext('2d', { willReadFrequently: true });
                if (!cx) continue;
                cx.drawImage(im, 0, 0, cw, ch);
                var d = cx.getImageData(0, 0, cw, ch).data;
                var sum = 0, n = cw * ch;
                for (var p = 0; p < n; p++) {
                    var o = p << 2;
                    sum += (d[o] + d[o + 1] + d[o + 2]) / 3;
                }
                var avg = sum / n;
                // Ciemne tło / już „nocne” logo → nie invertuj (biały napis Market zostaje)
                if (avg < 110) im.setAttribute('data-su-logo-light', '1');
            } catch (eL) {
                // CORS — bezpieczniej bez invert na sezonowym Market
                im.setAttribute('data-su-logo-light', '1');
            }
        }
    }

    /**
     * Packshoty v4:
     * FG hole-fill (chroni biały środek), flatness vs JPEG, hard/soft keying,
     * erozja + dekontaminacja halo (jimmy) + dokosz białej obwódki.
     */
    function usunBialeTloZCanvas(img) {
        if (!img || img.getAttribute('data-su-nobg') === '1') return;
        if (czyPominPackshot(img)) {
            img.setAttribute('data-su-nobg', 'skip-logo');
            return;
        }
        var nw = img.naturalWidth || 0;
        var nh = img.naturalHeight || 0;
        if (nw < 24 || nh < 24) return;

        var maxEdge = 640;
        var scale = Math.min(1, maxEdge / Math.max(nw, nh));
        var w = Math.max(1, Math.round(nw * scale));
        var h = Math.max(1, Math.round(nh * scale));
        var lowQ = Math.max(nw, nh) < 280 || scale < 0.55;

        var canvas = document.createElement('canvas');
        canvas.width = w;
        canvas.height = h;
        var ctx = canvas.getContext('2d', { willReadFrequently: true });
        if (!ctx) return;
        try {
            ctx.imageSmoothingEnabled = false;
            ctx.drawImage(img, 0, 0, w, h);
            var imageData = ctx.getImageData(0, 0, w, h);
        } catch (corsErr) {
            img.setAttribute('data-su-nobg', 'cors');
            return;
        }

        var data = imageData.data;
        var n = w * h;
        var orig = new Uint8ClampedArray(data);
        var luma = new Float32Array(n);
        for (var li = 0; li < n; li++) {
            var lo = li << 2;
            luma[li] = data[lo] * 0.299 + data[lo + 1] * 0.587 + data[lo + 2] * 0.114;
        }

        // Lokalna wariancja 3×3 — płaskie tło vs tekstura produktu / bloki JPEG
        var lvar = new Float32Array(n);
        var varSum = 0, varN = 0;
        for (var vy = 1; vy < h - 1; vy++) {
            for (var vx = 1; vx < w - 1; vx++) {
                var vi = vy * w + vx;
                var s = 0, s2 = 0, c = 0;
                for (var dy = -1; dy <= 1; dy++) {
                    for (var dx = -1; dx <= 1; dx++) {
                        var v = luma[vi + dy * w + dx];
                        s += v; s2 += v * v; c++;
                    }
                }
                var mean = s / c;
                var vv = s2 / c - mean * mean;
                if (vv < 0) vv = 0;
                lvar[vi] = vv;
                if (vx === 1 || vy === 1 || vx === w - 2 || vy === h - 2) {
                    varSum += vv; varN++;
                }
            }
        }
        var borderVar = varN ? varSum / varN : 10;
        var flatThr = Math.max(lowQ ? 28 : 14, borderVar * 2.2);
        var EDGE_STOP = lowQ ? 36 : 48;

        var edge = new Float32Array(n);
        for (var ey = 1; ey < h - 1; ey++) {
            for (var ex = 1; ex < w - 1; ex++) {
                var e0 = ey * w + ex;
                var gx =
                    -luma[e0 - w - 1] + luma[e0 - w + 1] +
                    -2 * luma[e0 - 1] + 2 * luma[e0 + 1] +
                    -luma[e0 + w - 1] + luma[e0 + w + 1];
                var gy =
                    -luma[e0 - w - 1] - 2 * luma[e0 - w] - luma[e0 - w + 1] +
                    luma[e0 + w - 1] + 2 * luma[e0 + w] + luma[e0 + w + 1];
                edge[e0] = Math.sqrt(gx * gx + gy * gy);
            }
        }

        var fg = new Uint8Array(n);
        for (var fi = 0; fi < n; fi++) {
            var fo = fi << 2;
            var fr = data[fo], fgC = data[fo + 1], fb = data[fo + 2];
            var chroma = Math.max(fr, fgC, fb) - Math.min(fr, fgC, fb);
            if (luma[fi] < 200 || chroma > 34 ||
                (luma[fi] < 238 && edge[fi] > 50) ||
                (luma[fi] < 248 && lvar[fi] > flatThr * 1.6)) {
                fg[fi] = 1;
            }
        }

        // Dziury w FG (biały środek opakowania zamknięty etykietą) → też FG
        var reach = new Uint8Array(n);
        var rq = new Int32Array(n);
        var rh = 0, rt = 0;
        function seedReach(i) {
            if (i < 0 || i >= n || reach[i] || fg[i]) return;
            reach[i] = 1;
            rq[rt++] = i;
        }
        for (var xr = 0; xr < w; xr++) { seedReach(xr); seedReach((h - 1) * w + xr); }
        for (var yr = 0; yr < h; yr++) { seedReach(yr * w); seedReach(yr * w + w - 1); }
        while (rh < rt) {
            var rp = rq[rh++];
            var rxx = rp % w;
            if (rxx > 0) seedReach(rp - 1);
            if (rxx + 1 < w) seedReach(rp + 1);
            if (rp >= w) seedReach(rp - w);
            if (rp + w < n) seedReach(rp + w);
        }
        for (var hi0 = 0; hi0 < n; hi0++) {
            if (!fg[hi0] && !reach[hi0]) fg[hi0] = 1;
        }

        function dilateFg(src) {
            var out = new Uint8Array(n);
            for (var y = 0; y < h; y++) {
                for (var x = 0; x < w; x++) {
                    var p = y * w + x;
                    if (src[p]) { out[p] = 1; continue; }
                    var hit = 0;
                    for (var dy = -1; dy <= 1 && !hit; dy++) {
                        for (var dx = -1; dx <= 1 && !hit; dx++) {
                            var nx = x + dx, ny = y + dy;
                            if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                            if (src[ny * w + nx]) hit = 1;
                        }
                    }
                    out[p] = hit;
                }
            }
            return out;
        }
        fg = dilateFg(dilateFg(fg));

        var clusters = [];
        var perimeter = Math.max(1, 2 * (w + h) - 4);
        var step = Math.max(1, (perimeter / 512) | 0);
        function pushProbe(i) {
            var o = i << 2;
            if (data[o + 3] < 16) return;
            var r = data[o], g = data[o + 1], b = data[o + 2];
            if (luma[i] < 230) return;
            if (Math.max(r, g, b) - Math.min(r, g, b) > 24) return;
            var best = null, bestD = 1e15;
            for (var ci = 0; ci < clusters.length; ci++) {
                var cl = clusters[ci];
                var cr = cl.sr / cl.n, cg = cl.sg / cl.n, cb = cl.sb / cl.n;
                var d = (r - cr) * (r - cr) + (g - cg) * (g - cg) + (b - cb) * (b - cb);
                if (d < bestD) { bestD = d; best = cl; }
            }
            if (best && bestD <= 28 * 28 * 3) {
                best.sr += r; best.sg += g; best.sb += b; best.n++;
            } else if (clusters.length < 6) {
                clusters.push({ sr: r, sg: g, sb: b, n: 1 });
            }
        }
        for (var x = 0; x < w; x += step) { pushProbe(x); pushProbe((h - 1) * w + x); }
        for (var y = 0; y < h; y += step) { pushProbe(y * w); pushProbe(y * w + w - 1); }
        if (!clusters.length) {
            img.setAttribute('data-su-nobg', 'skip');
            return;
        }
        var reps = clusters.map(function(cl) {
            return [Math.round(cl.sr / cl.n), Math.round(cl.sg / cl.n), Math.round(cl.sb / cl.n)];
        });

        var thrHard = lowQ ? 16 : 11;
        var thrSoft = lowQ ? 28 : 22;
        var thrHard2 = thrHard * thrHard * 3;
        var thrSoft2 = thrSoft * thrSoft * 3;

        function distBg2(i) {
            var o = i << 2;
            var r = data[o], g = data[o + 1], b = data[o + 2];
            var best = 1e15;
            for (var ri = 0; ri < reps.length; ri++) {
                var dr = r - reps[ri][0], dg = g - reps[ri][1], db = b - reps[ri][2];
                var d = dr * dr + dg * dg + db * db;
                if (d < best) best = d;
            }
            return best;
        }

        function moznaFlood(i) {
            if (fg[i]) return false;
            if (data[(i << 2) + 3] < 16) return true;
            if (luma[i] < 226) return false;
            if (edge[i] >= EDGE_STOP) return false;
            var d2 = distBg2(i);
            if (d2 > thrSoft2) return false;
            // Soft pas tylko przez płaskie tło — nie w teksturę białego produktu / JPEG
            if (d2 > thrHard2 && lvar[i] > flatThr) return false;
            return true;
        }

        var rogi = [0, w - 1, (h - 1) * w, (h - 1) * w + w - 1];
        var rogiOk = 0;
        for (var rk = 0; rk < 4; rk++) if (moznaFlood(rogi[rk])) rogiOk++;
        if (rogiOk < 2) {
            img.setAttribute('data-su-nobg', 'skip');
            return;
        }

        var mask = new Uint8Array(n);
        var q = new Int32Array(n);
        var qh = 0, qt = 0;
        function seed(i) {
            if (i < 0 || i >= n || mask[i] || !moznaFlood(i)) return;
            mask[i] = 1;
            q[qt++] = i;
        }
        for (var x2 = 0; x2 < w; x2++) { seed(x2); seed((h - 1) * w + x2); }
        for (var y2 = 0; y2 < h; y2++) { seed(y2 * w); seed(y2 * w + w - 1); }
        while (qh < qt) {
            var i = q[qh++];
            var xx = i % w;
            if (xx > 0) seed(i - 1);
            if (xx + 1 < w) seed(i + 1);
            if (i >= w) seed(i - w);
            if (i + w < n) seed(i + w);
        }

        function erodeBg(src) {
            var out = new Uint8Array(n);
            for (var y = 0; y < h; y++) {
                for (var x = 0; x < w; x++) {
                    var p = y * w + x;
                    if (!src[p]) continue;
                    var ok = 1;
                    for (var dy = -1; dy <= 1 && ok; dy++) {
                        for (var dx = -1; dx <= 1 && ok; dx++) {
                            var nx = x + dx, ny = y + dy;
                            if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                            if (!src[ny * w + nx]) ok = 0;
                        }
                    }
                    out[p] = ok;
                }
            }
            return out;
        }
        mask = erodeBg(erodeBg(mask));
        if (lowQ) mask = erodeBg(mask);

        var removed = 0;
        for (var mi = 0; mi < n; mi++) if (mask[mi]) removed++;
        var ratio = removed / n;
        if (ratio < 0.03 || ratio > 0.88) {
            img.setAttribute('data-su-nobg', ratio > 0.88 ? 'too-much' : 'few');
            return;
        }

        for (var pi = 0; pi < n; pi++) {
            var o2 = pi << 2;
            if (!mask[pi] || fg[pi]) continue;
            var d2 = distBg2(pi);
            if (d2 <= thrHard2) {
                data[o2 + 3] = 0;
            } else if (d2 <= thrSoft2) {
                var t = (Math.sqrt(d2 / 3) - thrHard) / Math.max(1, thrSoft - thrHard);
                if (t < 0) t = 0;
                if (t > 1) t = 1;
                data[o2 + 3] = (255 * t) | 0;
            } else {
                mask[pi] = 0;
            }
        }

        // Dekontaminacja RGB na półprzezroczystych krawędziach (usuwa białą obwódkę)
        for (var di = 0; di < n; di++) {
            var od = di << 2;
            var a0 = data[od + 3];
            if (a0 <= 8 || a0 >= 250) continue;
            var dx0 = di % w, dy0 = (di / w) | 0;
            var found = 0;
            for (var dy = -2; dy <= 2 && !found; dy++) {
                for (var dx = -2; dx <= 2 && !found; dx++) {
                    var sx = dx0 + dx, sy = dy0 + dy;
                    if (sx < 0 || sy < 0 || sx >= w || sy >= h) continue;
                    var ni = sy * w + sx;
                    var no = ni << 2;
                    if (data[no + 3] < 250) continue;
                    if (fg[ni] || luma[ni] < 235) {
                        data[od] = data[no];
                        data[od + 1] = data[no + 1];
                        data[od + 2] = data[no + 2];
                        found = 1;
                    }
                }
            }
        }

        // Dokosz residualnego białego halo: jasny + płaski + większość sąsiadów transparent
        for (var hi = 0; hi < n; hi++) {
            if (fg[hi]) continue;
            var ho = hi << 2;
            if (data[ho + 3] < 200) continue;
            if (luma[hi] < 242) continue;
            if (lvar[hi] > flatThr * 1.3) continue;
            var px = hi % w, py = (hi / w) | 0;
            var tr = 0, ngh = 0;
            for (var dy = -1; dy <= 1; dy++) {
                for (var dx = -1; dx <= 1; dx++) {
                    if (!dx && !dy) continue;
                    var sx = px + dx, sy = py + dy;
                    if (sx < 0 || sy < 0 || sx >= w || sy >= h) continue;
                    ngh++;
                    if (data[((sy * w + sx) << 2) + 3] < 40) tr++;
                }
            }
            if (ngh && tr * 2 >= ngh * 1.2) data[ho + 3] = 0;
        }

        // Przywróć przezroczyste wyspy niepołączone z ramką (dziury w środku)
        var edgeT = new Uint8Array(n);
        var q2 = new Int32Array(n);
        var h2 = 0, t2 = 0;
        function seedT(i) {
            if (i < 0 || i >= n || edgeT[i]) return;
            if (data[(i << 2) + 3] > 8) return;
            edgeT[i] = 1;
            q2[t2++] = i;
        }
        for (var x3 = 0; x3 < w; x3++) { seedT(x3); seedT((h - 1) * w + x3); }
        for (var y3 = 0; y3 < h; y3++) { seedT(y3 * w); seedT(y3 * w + w - 1); }
        while (h2 < t2) {
            var ii = q2[h2++];
            var xx2 = ii % w;
            if (xx2 > 0) seedT(ii - 1);
            if (xx2 + 1 < w) seedT(ii + 1);
            if (ii >= w) seedT(ii - w);
            if (ii + w < n) seedT(ii + w);
        }
        for (var hj = 0; hj < n; hj++) {
            var hjo = hj << 2;
            if (data[hjo + 3] <= 8 && !edgeT[hj]) {
                data[hjo] = orig[hjo];
                data[hjo + 1] = orig[hjo + 1];
                data[hjo + 2] = orig[hjo + 2];
                data[hjo + 3] = 255;
            }
        }

        ctx.putImageData(imageData, 0, 0);
        try {
            var url = canvas.toDataURL('image/png');
            img.src = url;
            img.setAttribute('data-su-nobg', '1');
            img.style.backgroundColor = 'transparent';
            img.style.backgroundImage = 'none';
        } catch (eOut) {
            img.setAttribute('data-su-nobg', 'fail');
        }
    }

    function kolejkaPackshotow() {
        if (window.__sklepUnileverPackshotBusy) return;
        oznaczLogoMarket();
        var sel =
            'img.product-image-photo, .product-item-photo img, .product-item-info img,' +
            ' .product.media img, .gallery-placeholder img, .fotorama__stage__frame img,' +
            ' .products-grid img, .products-list img, .widget-product-grid img,' +
            ' img[src*="catalog/product"]';
        var imgs = document.querySelectorAll(sel);
        var lista = [];
        for (var i = 0; i < imgs.length && lista.length < 48; i++) {
            var im = imgs[i];
            if (!im) continue;
            if (im.getAttribute('data-su-cut-v') !== '4') {
                im.setAttribute('data-su-cut-v', '4');
                var oldMark = im.getAttribute('data-su-nobg');
                if (oldMark && oldMark !== 'logo' && oldMark !== 'skip-logo' &&
                    oldMark !== 'cors') {
                    im.removeAttribute('data-su-nobg');
                }
            }
            if (im.getAttribute('data-su-nobg')) continue;
            if (czyPominPackshot(im)) {
                im.setAttribute('data-su-nobg', 'skip-logo');
                continue;
            }
            if (!im.complete || !(im.naturalWidth > 0)) {
                if (!im.getAttribute('data-su-nobg-listen')) {
                    im.setAttribute('data-su-nobg-listen', '1');
                    im.addEventListener('load', function() {
                        this.removeAttribute('data-su-nobg');
                        setTimeout(kolejkaPackshotow, 60);
                    }, { once: true });
                }
                continue;
            }
            lista.push(im);
        }
        if (!lista.length) return;
        window.__sklepUnileverPackshotBusy = true;
        var idx = 0;
        function krok() {
            if (idx >= lista.length) {
                window.__sklepUnileverPackshotBusy = false;
                return;
            }
            try { usunBialeTloZCanvas(lista[idx]); } catch (eP) {}
            idx++;
            setTimeout(krok, 36);
        }
        setTimeout(krok, 0);
    }

    window.__sklepUnileverPackshotBg = kolejkaPackshotow;

    try {
        var style = document.createElement('style');

        style.id = STYLE_ID;
        style.type = 'text/css';
        style.textContent = css;

        (document.head || document.documentElement)
            .appendChild(style);

        document.documentElement.setAttribute(
            'data-sklep-unilever-theme',
            'dark-v7'
        );
        try { localStorage.setItem('su_ciemny', '1'); } catch (eLs) {}
        try {
            document.documentElement.classList.remove('su-dark-pending');
        } catch (eRev) {}

        odswiezMotyw();
        oznaczLogoMarket();
        kolejkaPackshotow();

        // NineBits / Luma / Page Builder dokłada białe CSS po loadzie
        try {
            if (!window.__sklepUnileverDarkObs) {
                var obsTimer = null;
                var obs = new MutationObserver(function() {
                    if (obsTimer) return;
                    obsTimer = setTimeout(function() {
                        obsTimer = null;
                        odswiezMotyw();
                        kolejkaPackshotow();
                    }, 120);
                });
                window.__sklepUnileverDarkObs = obs;
                if (document.documentElement) {
                    obs.observe(document.documentElement, {
                        attributes: true,
                        attributeFilter: ['class', 'style'],
                        childList: true,
                        subtree: true
                    });
                }
            }
        } catch (e2) {}

        setTimeout(odswiezMotyw, 400);
        setTimeout(kolejkaPackshotow, 500);
        setTimeout(odswiezMotyw, 1200);
        setTimeout(kolejkaPackshotow, 1300);
        setTimeout(odswiezMotyw, 2800);
        setTimeout(kolejkaPackshotow, 3000);
        setTimeout(odswiezMotyw, 5000);
        setTimeout(kolejkaPackshotow, 5200);

    } catch (e) {
        // Bez logowania danych użytkownika.
    }

    return true;
})();
true;"""

    val CIEMNY_MOTYW: String = (
        CIEMNY_MOTYW_A +
        CIEMNY_MOTYW_B +
        CIEMNY_MOTYW_C
    )


    /**
     * Ukrywa powierzchnie reklamowe Magento w WebView (host sklepu only):
     * 1) baner partnerski Philips / kody rabatowe (.mini-baner-coupons, Ambanners)
     * 2) auto-slajder hero na home (Owl: .slider-banner-product / .banner-container)
     * Nie rusza siatek produktów (HIT), nawigacji, wyszukiwarki ani koszyka.
     */
    const val UKRYJ_BANERY_PROMO = """
(function() {
    'use strict';
    var host = (window.location.hostname || '').toLowerCase();
    if (host !== 'sklepfirmowyunilever.pl' && host !== 'www.sklepfirmowyunilever.pl') {
        return true;
    }

    var STYLE_ID = 'sklep-unilever-hide-promo-banners';
    var css =
        '/* Philips / kody rabatowe AGD */' +
        '.mini-baner-coupons,' +
        '.ambanners:has(.mini-baner-coupons),' +
        '.ambanners:has(a[href*="wspolpraca-z-philips"]),' +
        'a[href*="wspolpraca-z-philips"],' +
        'a.img-mini-baner-coupons[href*="philips"],' +
        'img.img-mini-baner1-coupons,' +
        /* Hero rotator reklamowy (Coccolino / Hellmanns / marki) — nie produkty HIT */ +
        '.home-page-container.banner-container,' +
        '.slider-banner-product,' +
        '.slider-banner-product .slider-banner,' +
        '.slider-banner.slider-banner-padding.owl-carousel,' +
        '.cms-index-index .slider-banner-2,' +
        '.cms-index-index .slider-banner.owl-carousel {' +
        'display:none!important;visibility:hidden!important;' +
        'height:0!important;max-height:0!important;overflow:hidden!important;' +
        'margin:0!important;padding:0!important;border:none!important;' +
        'pointer-events:none!important;}';

    function wstawCss() {
        var s = document.getElementById(STYLE_ID);
        if (!s) {
            s = document.createElement('style');
            s.id = STYLE_ID;
            (document.head || document.documentElement).appendChild(s);
        }
        if (s.textContent !== css) s.textContent = css;
    }

    function ukryjEl(el) {
        if (!el || !el.style) return;
        try {
            el.style.setProperty('display', 'none', 'important');
            el.style.setProperty('visibility', 'hidden', 'important');
            el.style.setProperty('height', '0', 'important');
            el.style.setProperty('max-height', '0', 'important');
            el.style.setProperty('overflow', 'hidden', 'important');
            el.style.setProperty('pointer-events', 'none', 'important');
        } catch (e) {}
    }

    function zatrzymajOwl(root) {
        if (!root) return;
        try {
            if (window.jQuery && jQuery.fn && typeof jQuery.fn.owlCarousel === 'function') {
                var jq = jQuery(root);
                try { jq.trigger('stop.owl.autoplay'); } catch (e1) {}
                try { jq.trigger('destroy.owl.carousel'); } catch (e2) {}
            }
        } catch (e) {}
    }

    function ukryjPowierzchnie() {
        wstawCss();
        var selektory = [
            '.mini-baner-coupons',
            '.ambanners:has(.mini-baner-coupons)',
            '.ambanners:has(a[href*="wspolpraca-z-philips"])',
            'a[href*="wspolpraca-z-philips"]',
            '.home-page-container.banner-container',
            '.slider-banner-product',
            '.slider-banner.slider-banner-padding.owl-carousel',
            '.cms-index-index .slider-banner-2'
        ];
        for (var i = 0; i < selektory.length; i++) {
            var nodes = document.querySelectorAll(selektory[i]);
            for (var j = 0; j < nodes.length; j++) {
                var el = nodes[j];
                if (el.matches && (
                    el.matches('.owl-carousel') ||
                    el.matches('.slider-banner') ||
                    el.querySelector('.owl-carousel, .slider-banner')
                )) {
                    zatrzymajOwl(el.matches('.owl-carousel') ? el : el.querySelector('.owl-carousel'));
                }
                ukryjEl(el);
            }
        }
        // Fallback bez :has() — Ambanners z Philipsem
        document.querySelectorAll('.ambanners, [class*="ambanner"]').forEach(function(box) {
            if (
                box.querySelector('.mini-baner-coupons, a[href*="wspolpraca-z-philips"], img.img-mini-baner1-coupons')
            ) {
                ukryjEl(box);
            }
        });
    }

    ukryjPowierzchnie();
    if (!window.__sklepUnileverHidePromoObs) {
        try {
            var t = null;
            var obs = new MutationObserver(function() {
                if (t) return;
                t = setTimeout(function() {
                    t = null;
                    ukryjPowierzchnie();
                }, 200);
            });
            window.__sklepUnileverHidePromoObs = obs;
            if (document.documentElement) {
                obs.observe(document.documentElement, { childList: true, subtree: true });
            }
        } catch (eObs) {}
    }
    setTimeout(ukryjPowierzchnie, 400);
    setTimeout(ukryjPowierzchnie, 1200);
    setTimeout(ukryjPowierzchnie, 2800);
    return true;
})();
true;
"""

    /**
     * 1) Meetanshi „PRZEJDŹ DO SKLEPU”
     * 2) Amasty modal „Akceptuj wszystkie” (zasłania formularz — krytyczne)
     * Retry wewnątrz, bo modal ładuje się przez Knockout z opóźnieniem.
     */
    const val CIASTECZKA = """
(function() {
    if (window.__sklepikCiasteczkaTrwa) return;
    window.__sklepikCiasteczkaTrwa = true;
    function post(info) {
        if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'ciasteczka', sukces: true, info: info });
    }
    function widoczny(el) {
        if (!el) return false;
        if (el.getAttribute && el.getAttribute('aria-hidden') === 'true') return false;
        var st = window.getComputedStyle(el);
        if (st.display === 'none' || st.visibility === 'hidden' || Number(st.opacity) < 0.05) return false;
        var r = el.getBoundingClientRect();
        if (r.width < 2 || r.height < 2) return false;
        // Widoczny choćby częściowo w viewportcie (banner bywa przy dolnej/górnej krawędzi)
        if (r.bottom < 0 || r.top > (window.innerHeight || 0) + 40) return false;
        return true;
    }
    function kliknij(el) {
        if (!el || !widoczny(el)) return false;
        if (el.disabled) return false;
        try { el.scrollIntoView({ block: 'center', inline: 'nearest' }); } catch (e) {}
        try { el.focus(); } catch (e) {}
        try { el.click(); return true; } catch (e) { return false; }
    }
    function ukryj(el) {
        if (!el) return;
        el.style.setProperty('display', 'none', 'important');
        el.style.setProperty('visibility', 'hidden', 'important');
        el.style.setProperty('pointer-events', 'none', 'important');
        el.style.setProperty('opacity', '0', 'important');
        el.classList.remove('_show', 'show', 'active', 'open');
        try { el.setAttribute('aria-hidden', 'true'); } catch (e) {}
    }
    function amastyOtwarte() {
        return document.querySelector('.amgdprcookie-modal-container._show, .modal-popup.amgdprcookie-modal-container._show, aside.amgdprcookie-modal-container._show');
    }
    function meetanshiWidoczny() {
        var n = document.getElementById('m-cookienotice') || document.getElementById('action-custom-css');
        return n && widoczny(n);
    }
    function kliknijAmasty() {
        var modal = amastyOtwarte() || document.querySelector('.amgdprcookie-modal-container, [data-role=gdpr-cookie-container]');
        var btn = (modal && (modal.querySelector('button.amgdprcookie-button.-allow') || modal.querySelector('.amgdprcookie-button.-allow'))) ||
            document.querySelector('button.amgdprcookie-button.-allow') ||
            document.querySelector('.amgdprcookie-buttons-block .amgdprcookie-button.-allow') ||
            document.querySelector('button.amgdprcookie-button.-save') ||
            document.querySelector('[data-amcookie-js="allow"]');
        if (btn && kliknij(btn)) { post('AMASTY_ALLOW'); return true; }
        var all = document.querySelectorAll('button, a, [role=button]');
        for (var i = 0; i < all.length; i++) {
            if (!widoczny(all[i])) continue;
            var t = ((all[i].textContent || '') + '').toLowerCase().replace(/\s+/g, ' ').trim();
            if (t.indexOf('akceptuj wszystkie') >= 0 || t.indexOf('allow all') >= 0 ||
                t.indexOf('zaakceptuj wszystkie') >= 0 || t === 'akceptuję' || t === 'akceptuje') {
                if (kliknij(all[i])) { post('TEKST:akceptuj wszystkie'); return true; }
            }
        }
        return false;
    }
    function kliknijPrzejdz() {
        // Copilot: klikaj TYLKO w kontenerze Meetanshi, cookieNoticeAccept na końcu
        var kontener = document.getElementById('m-cookienotice') ||
            document.getElementById('action-custom-css') ||
            document.querySelector('.m-cookienotice');
        if (!kontener || !widoczny(kontener)) return false;
        var selektory = [
            'a.m-button.m-accept', 'a.m-accept', 'a.m-button',
            'button.m-accept', 'button.m-button', '[role="button"].m-accept'
        ];
        for (var s = 0; s < selektory.length; s++) {
            var btn = kontener.querySelector(selektory[s]);
            if (btn && kliknij(btn)) { post('PRZEJDZ_DO_SKLEPU'); return true; }
        }
        var els = kontener.querySelectorAll('a, button, [role="button"]');
        for (var i = 0; i < els.length; i++) {
            if (!widoczny(els[i])) continue;
            var tekst = ((els[i].textContent || '') + '').toLowerCase().replace(/\s+/g, ' ').trim();
            if (tekst.indexOf('przejdź do sklepu') >= 0 || tekst.indexOf('przejdz do sklepu') >= 0 ||
                tekst.indexOf('przejdź dalej') >= 0 || tekst.indexOf('przejdz dalej') >= 0) {
                if (kliknij(els[i])) { post('TEKST:przejdz do sklepu'); return true; }
            }
        }
        if (typeof window.cookieNoticeAccept === 'function') {
            try { window.cookieNoticeAccept(); post('cookieNoticeAccept()'); return true; } catch (e) {}
        }
        return false;
    }
    function bannerJeszczeWidoczny() {
        return !!amastyOtwarte() || meetanshiWidoczny() ||
            !!document.querySelector('#m-cookienotice:not([style*="display: none"]), .amgdprcookie-modal-container._show');
    }
    var proba = 0;
    var ostatniKlik = 0;
    function tick() {
        proba++;
        var teraz = Date.now();
        var hitPrzejdz = false;
        var hitAmasty = false;
        if (teraz - ostatniKlik >= 1000) {
            hitPrzejdz = kliknijPrzejdz();
            if (!hitPrzejdz) hitAmasty = kliknijAmasty();
            if (hitPrzejdz || hitAmasty) ostatniKlik = teraz;
        }
        if (!hitPrzejdz && !bannerJeszczeWidoczny()) {
            // nic
        } else if (!hitPrzejdz && proba >= 3) {
            // Meetanshi bywa sticky — ukryj dopiero po kilku próbach kliknięcia
            ukryj(document.getElementById('m-cookienotice'));
            ukryj(document.getElementById('action-custom-css'));
            ukryj(document.querySelector('.m-cookienotice'));
        }
        if (!bannerJeszczeWidoczny() || proba >= 16) {
            var m = amastyOtwarte();
            if (m) {
                kliknijAmasty();
                ukryj(m);
                ukryj(document.querySelector('.modals-overlay'));
            }
            ukryj(document.getElementById('m-cookienotice'));
            ukryj(document.getElementById('action-custom-css'));
            document.body.classList.remove('_has-modal');
            document.body.style.setProperty('overflow', 'auto', 'important');
            window.__sklepikCiasteczkaTrwa = false;
            post(bannerJeszczeWidoczny() ? 'PARTIAL' : 'DONE');
            return;
        }
        setTimeout(tick, 550);
    }
    tick();
})();
true;
"""

    /** Wspólne helpery widoczności / „czy to sklep zalogowany”. */
    private const val JS_HELPERY = """
    // Copilot FIX_AUTOLOGIN_UI_V1: widoczność bez odrzucania poza viewportem przed scroll
    function sklepikWidoczny(el) {
        if (!el || !el.isConnected) return false;
        var p = el;
        while (p && p.nodeType === 1) {
            if (p.hasAttribute && p.hasAttribute('hidden')) return false;
            if (p.getAttribute && p.getAttribute('aria-hidden') === 'true') return false;
            var st = window.getComputedStyle(p);
            if (st.display === 'none' || st.visibility === 'hidden' ||
                st.visibility === 'collapse' || Number(st.opacity) < 0.05) return false;
            if (p.id === 'authenticationPopup' &&
                (st.display === 'none' || p.style.display === 'none')) return false;
            p = p.parentElement;
        }
        var rect = el.getBoundingClientRect();
        return rect.width >= 2 && rect.height >= 2;
    }
    function sklepikWViewport(el) {
        if (!sklepikWidoczny(el)) return false;
        var r = el.getBoundingClientRect();
        var vh = window.innerHeight || document.documentElement.clientHeight;
        var vw = window.innerWidth || document.documentElement.clientWidth;
        return r.bottom > 0 && r.right > 0 && r.top < vh && r.left < vw;
    }
    function sklepikPrzygotujElement(el) {
        if (!sklepikWidoczny(el)) return false;
        try {
            if (!sklepikWViewport(el)) {
                el.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' });
            }
        } catch (e) {
            try { el.scrollIntoView(); } catch (ignored) {}
        }
        return sklepikWidoczny(el);
    }
    function sklepikKliknij(el) {
        if (!sklepikPrzygotujElement(el)) return false;
        if (el.disabled) return false;
        if (el.getAttribute && el.getAttribute('aria-disabled') === 'true') return false;
        try { el.focus({ preventScroll: true }); } catch (e) { try { el.focus(); } catch (ignored) {} }
        try {
            el.click();
            return true;
        } catch (e) {
            try {
                return el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, view: window }));
            } catch (ignored) { return false; }
        }
    }
    function sklepikUstawWartosc(el, val) {
        if (!sklepikPrzygotujElement(el)) return false;
        if (el.disabled || el.readOnly) return false;
        var wartosc = String(val);
        try { el.focus({ preventScroll: true }); } catch (e) { try { el.focus(); } catch (ignored) {} }
        try {
            var proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype :
                (el instanceof HTMLInputElement ? HTMLInputElement.prototype : null);
            if (!proto) return false;
            var desc = Object.getOwnPropertyDescriptor(proto, 'value');
            if (desc && typeof desc.set === 'function') desc.set.call(el, wartosc);
            else el.value = wartosc;
            el.dispatchEvent(new Event('input', { bubbles: true }));
            el.dispatchEvent(new Event('change', { bubbles: true }));
            return el.value === wartosc;
        } catch (e) { return false; }
    }
    function sklepikCzyStronaHasla() {
        // UWAGA: Magento trzyma ukryte #pass / #login-form też na /access i na home —
        // NIE wolno brać samego istnienia w DOM. Tylko URL login LUB WIDOCZNE hasło.
        var href = (location.href || '').toLowerCase();
        var bodyCls = (document.body && document.body.className) || '';
        if (href.indexOf('customer/account/login') >= 0) return true;
        if (bodyCls.indexOf('customer-account-login') >= 0) return true;
        var pass = document.getElementById('pass') ||
            document.querySelector('input[name="login[password]"]');
        if (sklepikWidoczny(pass)) return true;
        return false;
    }
    function sklepikCzyBramkaAccess() {
        var href = (location.href || '').toLowerCase();
        var bodyCls = (document.body && document.body.className) || '';
        if (href.indexOf('/access') >= 0 || href.indexOf('validate-token-sms') >= 0) return true;
        if (bodyCls.indexOf('cms-access') >= 0 || bodyCls.indexOf('cms-validate-token-sms') >= 0) return true;
        if (sklepikWidoczny(document.getElementById('access_email'))) return true;
        if (sklepikWidoczny(document.getElementById('access_token'))) return true;
        return false;
    }
    /**
     * Znaczniki TYLKO po zalogowaniu.
     * UWAGA: Magento trzyma „Wyloguj” / .customer-welcome w zwiniętym dropdownie
     * (DIAG: logout.jest=true, widoczny=false) — wystarczy obecność w DOM, nie visibility.
     */
    function sklepikCzyZalogowanySklep() {
        if (sklepikCzyStronaHasla()) return false;
        if (sklepikCzyBramkaAccess()) return false;
        // 1) Link Wyloguj w DOM = sesja aktywna (nawet ukryty w menu)
        var logout = document.querySelector(
            'a[href*="customer/account/logout"], a[href*="/customer/account/logout/"]'
        );
        if (logout) return true;
        // 2) Blok powitania klienta Magento (często display:none do kliknięcia)
        if (document.querySelector('.customer-welcome, li.customer-welcome, .customer-name')) {
            return true;
        }
        // 3) Link „Moje konto” (nie login / create / forgotpassword)
        var linki = document.querySelectorAll('a[href*="customer/account"]');
        for (var i = 0; i < linki.length; i++) {
            var hk = (linki[i].getAttribute('href') || '').toLowerCase();
            if (hk.indexOf('login') >= 0) continue;
            if (hk.indexOf('create') >= 0) continue;
            if (hk.indexOf('forgot') >= 0) continue;
            if (hk.indexOf('logout') >= 0) return true;
            // /customer/account/ lub /customer/account (bez podścieżek auth)
            if (/customer\/account\/?$/.test(hk) || hk.indexOf('customer/account/') >= 0) {
                return true;
            }
        }
        return false;
    }
"""

    /** Wykrycie etapu formularza — tylko WIDOCZNE pola (ukryty #pass w popupie Magento nie liczy się). */
    val WYKRYJ = """
(function() {
$JS_HELPERY
    try {
        if (document.querySelector('.amgdprcookie-modal-container._show') ||
            (document.querySelector('button.amgdprcookie-button.-allow') && document.querySelector('.modals-overlay, .amgdprcookie-modal-container._show'))) {
            if (window.SklepikPost) window.SklepikPost({ type: 'WYKRYJ', wynik: 'COOKIE_BANNER' });
            return;
        }
        var meet = document.getElementById('m-cookienotice');
        if (meet && sklepikWidoczny(meet) && document.querySelector('a.m-button.m-accept')) {
            if (window.SklepikPost) window.SklepikPost({ type: 'WYKRYJ', wynik: 'COOKIE_BANNER' });
            return;
        }
        var href = (location.href || '').toLowerCase();
        // Kolejność: WIDOCZNE pola access → hasło → wybór metody → sesja.
        // Ukryte #pass na /access i na home NIE liczą się.
        var tokenField = document.getElementById('access_token') ||
            document.querySelector('input[name="access_token"]') ||
            document.querySelector('input[name="token"]');
        if (sklepikWidoczny(tokenField)) {
            if (window.SklepikPost) window.SklepikPost({ type: 'WYKRYJ', wynik: 'SMS_TOKEN_FIELD' });
            return;
        }
        var emailField = document.getElementById('access_email');
        if (sklepikWidoczny(emailField)) {
            if (window.SklepikPost) window.SklepikPost({ type: 'WYKRYJ', wynik: 'EMAIL_FIELD' });
            return;
        }
        // Prawdziwy ekran hasła: URL Magento login LUB widoczne #pass
        if (sklepikCzyStronaHasla()) {
            if (window.SklepikPost) window.SklepikPost({ type: 'WYKRYJ', wynik: 'PASSWORD_FIELD' });
            return;
        }
        // /access — wybór: Autologowanie / Kod SMS / Karta
        // (sklepikCzyStronaHasla już sprawdza widoczne #pass / login[password] — bez drugiego skanu)
        var naWyborzeUrl = (href.indexOf('/access') >= 0 || href.endsWith('/access')) &&
            href.indexOf('access-email') < 0 &&
            href.indexOf('access-code') < 0 &&
            href.indexOf('validate-token-sms') < 0 &&
            href.indexOf('customer/account') < 0;

        var maWyborMetod = false;

        if (naWyborzeUrl) {
            maWyborMetod =
                sklepikWidoczny(document.getElementById('ad_login')) ||
                !!document.querySelector(
                    '.access-azure-login, .autologin-content'
                );

            if (!maWyborMetod) {
                var linkSms = document.querySelector(
                    'a[href*="access-email"]'
                );

                if (!linkSms) {
                    linkSms = document.querySelector(
                        'a.pagebuilder-button-link[href*="access-email"]'
                    );
                }

                maWyborMetod = !!(
                    linkSms && sklepikWidoczny(linkSms)
                );
            }
        }
        if (maWyborMetod) {
            if (window.SklepikPost) window.SklepikPost({ type: 'WYKRYJ', wynik: 'ACCESS_METHOD_CHOICE' });
            return;
        }
        if (sklepikCzyZalogowanySklep()) {
            if (window.SklepikPost) window.SklepikPost({ type: 'WYKRYJ', wynik: 'ALREADY_LOGGED_IN' });
            return;
        }
        if (window.SklepikPost) window.SklepikPost({ type: 'WYKRYJ', wynik: 'NO_RECOGNIZED_ELEMENTS' });
    } catch (e) {
        if (window.SklepikLog) window.SklepikLog('wykryj: ' + e.message);
    }
})();
true;
""".trimIndent()

    val SESJA = """
(function() {
$JS_HELPERY
    try {
        var bodyCls = (document.body && document.body.className) || '';
        if (bodyCls.indexOf('cms-no-route') >= 0 || bodyCls.indexOf('noroute') >= 0) {
            if (window.SklepikPost) window.SklepikPost({ type: 'SESJA', wynik: 'NOT_FOUND' });
            return;
        }
        if (sklepikCzyStronaHasla()) {
            if (window.SklepikPost) window.SklepikPost({ type: 'WYKRYJ', wynik: 'PASSWORD_FIELD' });
            return;
        }
        if (sklepikCzyZalogowanySklep()) {
            if (window.SklepikPost) window.SklepikPost({ type: 'SESJA', wynik: 'LOGGED_IN' });
            return;
        }
        if (sklepikWidoczny(document.querySelector('#pass'))) {
            if (window.SklepikPost) window.SklepikPost({ type: 'WYKRYJ', wynik: 'PASSWORD_FIELD' });
            return;
        }
        var hrefSesja = (location.href || '').toLowerCase();
        // Uwaga: query ?access-email= na /customer/account/login NIE jest bramką /access
        // Po SMS Magento: /validate-token-sms?access-email=…
        var naBramceAccess = hrefSesja.indexOf('/access') >= 0 ||
            hrefSesja.indexOf('/access-email') >= 0 ||
            hrefSesja.indexOf('/access-code') >= 0 ||
            hrefSesja.indexOf('validate-token-sms') >= 0;
        if (sklepikWidoczny(document.getElementById('access_email')) ||
            sklepikWidoczny(document.getElementById('access_token')) ||
            naBramceAccess) {
            if (window.SklepikPost) window.SklepikPost({ type: 'SESJA', wynik: 'NEEDS_LOGIN' });
            return;
        }
        if (window.SklepikPost) window.SklepikPost({ type: 'SESJA', wynik: 'UNKNOWN' });
    } catch (e) {
        if (window.SklepikPost) window.SklepikPost({ type: 'SESJA', wynik: 'UNKNOWN' });
    }
})();
true;
""".trimIndent()

    fun skryptPrzekieruj(url: String): String {
        val json = JSONObject.quote(url)
        return """
        window.location.href = $json;
        true;
    """.trimIndent()
    }

    /**
     * Diagnostyka logowania — obecność/widoczność pól bez wartości i URL.
     * Filtr Logcat: tag `SklepLogin`.
     */
    val DIAG_STRONY = """
(function() {
$JS_HELPERY

    function opisPola(el) {
        if (!el) {
            return { jest: false };
        }

        return {
            jest: true,
            widoczny: sklepikWidoczny(el),
            disabled: !!el.disabled
        };
    }

    function opisSelektor(sel) {
        try {
            return opisPola(document.querySelector(sel));
        } catch (e) {
            return { jest: false };
        }
    }

    try {
        var dump = {
            type: 'DIAG',

            czyStronaHasla: sklepikCzyStronaHasla(),
            czyZalogowany: sklepikCzyZalogowanySklep(),

            pola: {
                access_email: opisPola(
                    document.getElementById('access_email')
                ),

                access_token: opisPola(
                    document.getElementById('access_token')
                ),

                pass: opisPola(
                    document.getElementById('pass')
                ),

                login_password: opisSelektor(
                    'input[name="login[password]"]'
                ),

                email_login: opisPola(
                    document.getElementById('email')
                ),

                ad_login: opisPola(
                    document.getElementById('ad_login')
                ),

                send2: opisPola(
                    document.getElementById('send2')
                ),

                form_login: opisSelektor(
                    'form#login-form'
                ),

                checkbox_privacy: opisSelektor(
                    'input[type="checkbox"][name*="privacy"]'
                ),

                azure: !!document.querySelector(
                    '.access-azure-login, .autologin-content'
                ),

                navigation: !!document.querySelector(
                    '.navigation'
                ),

                minicart: !!document.querySelector(
                    '.minicart-wrapper'
                )
            }
        };

        if (window.SklepikPost) {
            window.SklepikPost(dump);
        }

    } catch (e) {
        if (window.SklepikPost) {
            window.SklepikPost({
                type: 'DIAG',
                blad: 'DIAG_FAILED'
            });
        }
    }
})();
true;
""".trimIndent()

    /** Na /access wybierz „Kod SMS” → /access-email (nie Azure / nie karta). */
    val WYBIERZ_KOD_SMS = """
(function() {
    try {
        var a = document.querySelector('a[href*="access-email"]') ||
            document.querySelector('a.pagebuilder-button-link[href*="access-email"]');
        if (a) {
            try {
                a.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, view: window }));
            } catch (e) {}
            a.click();
            if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'wybor', sukces: true, info: 'KLIK_KOD_SMS' });
            return;
        }
        var links = document.querySelectorAll('a, button, span');
        for (var i = 0; i < links.length; i++) {
            var t = ((links[i].textContent || '') + '').toLowerCase().replace(/\s+/g, ' ').trim();
            if (t === 'kod sms' || t.indexOf('kod sms') >= 0) {
                var cel = links[i].closest('a') || links[i];
                try { cel.click(); } catch (e) {}
                if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'wybor', sukces: true, info: 'TEKST_KOD_SMS' });
                return;
            }
        }
        window.location.href = 'https://sklepfirmowyunilever.pl/access-email';
        if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'wybor', sukces: true, info: 'REDIRECT_ACCESS_EMAIL' });
    } catch (e) {
        window.location.href = 'https://sklepfirmowyunilever.pl/access-email';
    }
})();
true;
""".trimIndent()

    fun skryptWypelnijEmail(email: String): String {
        val bezpieczny = JSONObject.quote(email)
        return """
(function() {
$JS_HELPERY
    if (window.__sklepikEmailWyslany || window.__sklepikEmailWTrakcie) return;
    window.__sklepikEmailWTrakcie = true;
    setTimeout(function() {
        try {
            var emailInput = document.querySelector('#access_email');
            if (!emailInput) {
                window.__sklepikEmailWTrakcie = false;
                if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'email', sukces: false, info: 'EMAIL_FIELD_NOT_FOUND' });
                return;
            }
            if (!sklepikUstawWartosc(emailInput, $bezpieczny)) {
                window.__sklepikEmailWTrakcie = false;
                if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'email', sukces: false, info: 'EMAIL_VALUE_NOT_SET' });
                return;
            }
            var btn = document.querySelector('.action.submit.primary.btn-send-token') ||
                document.querySelector('button.action.submit.primary') ||
                document.querySelector('button[type="submit"]') ||
                document.querySelector('.btn-send-token');
            if (!btn) {
                window.__sklepikEmailWTrakcie = false;
                if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'email', sukces: false, info: 'SUBMIT_BUTTON_NOT_FOUND' });
                return;
            }
            var checkCount = 0;
            var sawBtnDisabled = false;
            function captchaWidget() {
                return !!(document.querySelector('textarea[name="g-recaptcha-response"]') ||
                    document.querySelector('.grecaptcha-badge') ||
                    document.querySelector('iframe[src*="recaptcha"]') ||
                    document.querySelector('iframe[src*="google.com/recaptcha"]') ||
                    (typeof grecaptcha !== 'undefined'));
            }
            function captchaToken() {
                var ta = document.querySelector('textarea[name="g-recaptcha-response"]');
                return !!(ta && ta.value && ta.value.length > 10);
            }
            function btnReady(el) {
                return !!(el && el.isConnected && !el.disabled && !el.classList.contains('disabled') &&
                    el.getAttribute('aria-disabled') !== 'true');
            }
            var checkReady = setInterval(function() {
                checkCount++;
                if (btn && (btn.disabled || btn.classList.contains('disabled') ||
                    btn.getAttribute('aria-disabled') === 'true')) {
                    sawBtnDisabled = true;
                }
                var isBtnReady = btnReady(btn);
                var hasToken = captchaToken();
                var hasWidget = captchaWidget();
                // Min. ~2s — daj reCAPTCHA czas na iframe/badge/token zanim cokolwiek klikniesz
                if (checkCount < 8) return;
                // Klik tylko gdy: token ALBO (widget + Magento odblokował przycisk po disabled)
                // ALBO (widget + przycisk gotowy po ≥3s). NIGDY sam isBtnReady bez captcha.
                var captchaOk = hasToken ||
                    (hasWidget && sawBtnDisabled && isBtnReady) ||
                    (hasWidget && isBtnReady && checkCount >= 12);
                if (captchaOk && isBtnReady) {
                    clearInterval(checkReady);
                    setTimeout(function() {
                        if (!btnReady(btn)) {
                            window.__sklepikEmailWTrakcie = false;
                            if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'email', sukces: false, info: 'EMAIL_BUTTON_NOT_READY' });
                            return;
                        }
                        if (!sklepikKliknij(btn)) {
                            window.__sklepikEmailWTrakcie = false;
                            if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'email', sukces: false, info: 'EMAIL_SUBMIT_FAILED' });
                            return;
                        }
                        window.__sklepikEmailWyslany = true;
                        window.__sklepikEmailWTrakcie = false;
                        if (window.SklepikPost) window.SklepikPost({ type: 'EMAIL_WYNIK', wynik: 'EMAIL_SENT' });
                    }, 400);
                    return;
                }
                // Max ~25s — bez force-kliku bez captcha (to powodowało refresh + pętlę)
                if (checkCount >= 100) {
                    clearInterval(checkReady);
                    window.__sklepikEmailWTrakcie = false;
                    if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'email', sukces: false, info: 'EMAIL_CAPTCHA_TIMEOUT' });
                }
            }, 250);
        } catch (err) {
            window.__sklepikEmailWTrakcie = false;
            if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'email', sukces: false, info: String(err.message) });
        }
    }, 250);
})();
true;
""".trimIndent()
    }

    fun skryptWypelnijSms(kod: String): String {
        val bezpieczny = JSONObject.quote(kod)
        return """
(function() {
$JS_HELPERY
    // Jak przy emailu: wpisz kod, POCZEKAJ aż captcha się załaduje, dopiero kliknij.
    if (window.__sklepikSmsWyslany || window.__sklepikSmsWTrakcie) return;
    window.__sklepikSmsWTrakcie = true;
    try {
        var smsField = document.getElementById('access_token') ||
            document.querySelector('input[name="access_token"]') ||
            document.querySelector('input[name="token"]') ||
            document.querySelector('input[id*="token"]') ||
            document.querySelector('input[name*="token"]') ||
            document.querySelector('input[type="tel"]');
        if (!smsField) {
            window.__sklepikSmsWTrakcie = false;
            if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'sms', sukces: false, info: 'SMS_FIELD_NOT_FOUND' });
            return;
        }
        if (!sklepikUstawWartosc(smsField, $bezpieczny)) {
            window.__sklepikSmsWTrakcie = false;
            if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'sms', sukces: false, info: 'SMS_VALUE_NOT_SET' });
            return;
        }
        if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'sms', sukces: true, info: 'SMS_WPISANY_CZEKAM_CAPTCHA' });
        var submitBtn = document.querySelector('.action.submit.primary.btn-send-token') ||
            document.querySelector('button.action.submit.primary') ||
            document.querySelector('button[type="submit"]') ||
            document.querySelector('input[type="submit"]');
        if (!submitBtn) {
            window.__sklepikSmsWTrakcie = false;
            if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'sms', sukces: false, info: 'SMS_SUBMIT_NOT_FOUND' });
            return;
        }
        var checkCount = 0;
        var sawBtnDisabled = false;
        function captchaWidget() {
            return !!(document.querySelector('textarea[name="g-recaptcha-response"]') ||
                document.querySelector('.grecaptcha-badge') ||
                document.querySelector('iframe[src*="recaptcha"]') ||
                document.querySelector('iframe[src*="google.com/recaptcha"]') ||
                (typeof grecaptcha !== 'undefined'));
        }
        function captchaToken() {
            var ta = document.querySelector('textarea[name="g-recaptcha-response"]');
            return !!(ta && ta.value && ta.value.length > 10);
        }
        function btnReady(el) {
            return !!(el && el.isConnected && !el.disabled && !el.classList.contains('disabled') &&
                el.getAttribute('aria-disabled') !== 'true');
        }
        var checkReady = setInterval(function() {
            checkCount++;
            if (submitBtn && (submitBtn.disabled || submitBtn.classList.contains('disabled') ||
                submitBtn.getAttribute('aria-disabled') === 'true')) {
                sawBtnDisabled = true;
            }
            var isBtnReady = btnReady(submitBtn);
            var hasToken = captchaToken();
            var hasWidget = captchaWidget();
            if (window.SklepikPost && (checkCount === 1 || checkCount === 8 || checkCount === 20)) {
                window.SklepikPost({ type: 'KROK', krok: 'sms', sukces: true, info: 'CZEKAM_CAPTCHA' });
            }
            // Min. ~2s na załadowanie invisible reCAPTCHA
            if (checkCount < 8) return;
            var captchaOk = hasToken ||
                (hasWidget && sawBtnDisabled && isBtnReady) ||
                (hasWidget && isBtnReady && checkCount >= 12);
            if (captchaOk && isBtnReady) {
                clearInterval(checkReady);
                setTimeout(function() {
                    if (!btnReady(submitBtn)) {
                        window.__sklepikSmsWTrakcie = false;
                        if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'sms', sukces: false, info: 'SMS_BUTTON_NOT_READY' });
                        return;
                    }
                    if (!sklepikKliknij(submitBtn)) {
                        window.__sklepikSmsWTrakcie = false;
                        if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'sms', sukces: false, info: 'SMS_SUBMIT_FAILED' });
                        return;
                    }
                    window.__sklepikSmsWyslany = true;
                    window.__sklepikSmsWTrakcie = false;
                    if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'sms', sukces: true, info: 'SMS_CODE_INJECTED' });
                }, 400);
                return;
            }
            if (checkCount >= 100) {
                clearInterval(checkReady);
                window.__sklepikSmsWTrakcie = false;
                if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'sms', sukces: false, info: 'SMS_CAPTCHA_TIMEOUT' });
            }
        }, 250);
    } catch (err) {
        window.__sklepikSmsWTrakcie = false;
        if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'sms', sukces: false, info: String(err.message) });
    }
})();
true;
""".trimIndent()
    }

    fun skryptWypelnijHaslo(haslo: String, email: String = ""): String {
        val bezpieczny = JSONObject.quote(haslo)
        val bezpiecznyEmail = JSONObject.quote(email)
        return """
(function() {
$JS_HELPERY
    if (window.jQuery && !window.jQuery.fn.validation) {
        window.jQuery.fn.validation = function() { return { valid: function() { return true; } }; };
    }
    // Pozwól na retry gdy poprzednia próba utknęła (poll captcha max ~30s)
    if (window.isProcessingLogin && window.__sklepikHasloTs &&
        (Date.now() - window.__sklepikHasloTs) < 32000) return;
    window.isProcessingLogin = true;
    window.__sklepikHasloTs = Date.now();

    function post(info) {
        if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'haslo', sukces: true, info: info });
    }
    function zaznaczJeden(gdpr) {
        if (!gdpr || gdpr.disabled) return false;
        if (gdpr.checked) return true;
        try {
            gdpr.checked = true;
            gdpr.dispatchEvent(new Event('input', { bubbles: true }));
            gdpr.dispatchEvent(new Event('change', { bubbles: true }));
            return gdpr.checked === true;
        } catch (e) {
            return false;
        }
    }
    function zaznaczCheckbox() {
        var ok = false;
        // Unilever: zgoda to często HIDDEN input value=0 → ustaw 1
        var ukryte = document.querySelectorAll(
            'input[name="amgdpr_agreement[statute_ap]"], input[name*="amgdpr_agreement"], input[type="hidden"][name*="gdpr"], input[type="hidden"][name*="statute"]'
        );
        for (var h = 0; h < ukryte.length; h++) {
            try {
                ukryte[h].value = '1';
                ukryte[h].setAttribute('value', '1');
                ukryte[h].dispatchEvent(new Event('input', { bubbles: true }));
                ukryte[h].dispatchEvent(new Event('change', { bubbles: true }));
                if (window.jQuery) {
                    try { window.jQuery(ukryte[h]).val('1').trigger('change'); } catch (e) {}
                }
                ok = true;
            } catch (e) {}
        }
        var selektory = [
            'input[type="checkbox"][id^="amprivacy-checkbox-"]',
            'input[type="checkbox"][name*="amgdpr_agreement"]',
            'input[type="checkbox"][name*="gdpr"]',
            'input[type="checkbox"][name*="privacy"]',
            'input[type="checkbox"][name*="statute"]',
            'input[type="checkbox"][id*="privacy"]',
            'input[type="checkbox"][id*="amprivacy"]',
            '.amprivacy-checkbox input[type="checkbox"]',
            '.amgdpr-form input[type="checkbox"]',
            'form#login-form input[type="checkbox"]',
            'form.form-login input[type="checkbox"]',
            '.form-customer-login input[type="checkbox"]',
            '#customer-login-form input[type="checkbox"]'
        ];
        for (var s = 0; s < selektory.length; s++) {
            var lista = document.querySelectorAll(selektory[s]);
            for (var i = 0; i < lista.length; i++) {
                if (zaznaczJeden(lista[i])) ok = true;
            }
        }
        // Etykiety / klikalne bloki regulaminu — bez bezwarunkowego click na label
        var labels = document.querySelectorAll('label, .amprivacy-checkbox, .statute-info, .amgdpr-checkbox, [data-amgdpr-js]');
        for (var L = 0; L < labels.length; L++) {
            var txt = ((labels[L].textContent || '') + '').toLowerCase();
            if (txt.indexOf('polityk') >= 0 || txt.indexOf('regulamin') >= 0 ||
                txt.indexOf('statut') >= 0 || txt.indexOf('zgadzam') >= 0 ||
                txt.indexOf('akceptuj') >= 0 || txt.indexOf('prywatno') >= 0) {
                var inp = labels[L].querySelector('input[type="checkbox"]');
                if (inp && zaznaczJeden(inp)) ok = true;
            }
        }
        return ok;
    }
    function captchaTokenObecny() {
        var ta = document.querySelector('textarea[name="g-recaptcha-response"]');
        return !!(ta && ta.value && ta.value.length > 10);
    }
    function captchaWidgetObecny() {
        return !!(document.querySelector('textarea[name="g-recaptcha-response"]') ||
            document.querySelector('.grecaptcha-badge') ||
            document.querySelector('iframe[src*="recaptcha"]') ||
            document.querySelector('iframe[src*="google.com/recaptcha"]') ||
            (typeof grecaptcha !== 'undefined'));
    }
    function przyciskLogowania() {
        return document.getElementById('send2') ||
            document.querySelector('button.action.login.primary') ||
            document.querySelector('#login-form button.action.primary') ||
            document.querySelector('#login-form button[type="submit"]') ||
            document.querySelector('button[type="submit"].action.login');
    }
    function przyciskGotowy(btn) {
        return !!(btn && btn.isConnected && !btn.disabled && !btn.classList.contains('disabled') &&
            btn.getAttribute('aria-disabled') !== 'true');
    }
    function sklepikDiagHaslo() {
        try {
            var btn = przyciskLogowania();
            var captcha = document.querySelector('textarea[name="g-recaptcha-response"]');
            var form = document.getElementById('login-form') || document.getElementById('customer-login-form');
            var pass = document.getElementById('pass') || document.querySelector('input[name="login[password]"]');
            var diag = {
                type: 'KROK',
                krok: 'haslo',
                sukces: true,
                info: 'LOGIN_DIAG',
                diag: {
                    buttonExists: !!btn,
                    buttonDisabled: btn ? !!btn.disabled : null,
                    buttonAriaDisabled: btn ? btn.getAttribute('aria-disabled') === 'true' : null,
                    buttonClassDisabled: btn ? btn.classList.contains('disabled') : null,
                    formExists: !!form,
                    passwordFieldExists: !!pass,
                    passwordFieldDisabled: pass ? !!pass.disabled : null,
                    captchaElementExists: !!captcha,
                    captchaTokenPresent: captcha ? !!(captcha.value && captcha.value.length > 10) : false
                }
            };
            if (window.SklepikPost) window.SklepikPost(diag);
        } catch (e) {
            if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'haslo', sukces: false, info: 'LOGIN_DIAG_FAILED' });
        }
    }

    try {
        function widoczny(el) {
            if (!el) return false;
            var st = window.getComputedStyle(el);
            if (st.display === 'none' || st.visibility === 'hidden') return false;
            var r = el.getBoundingClientRect();
            return r.width > 2 && r.height > 2;
        }
        // 0) Email na formularzu Magento login (często pusty mimo ?access-email=)
        var emailVal = $bezpiecznyEmail;
        if (emailVal) {
            var emailLogin = document.getElementById('email') ||
                document.querySelector('input[name="login[username]"]') ||
                document.querySelector('#login-form input[type="email"]');
            if (emailLogin) {
                if (sklepikUstawWartosc(emailLogin, emailVal)) {
                    post('EMAIL_LOGIN_WPISANY');
                }
            }
        }
        // 1) Hasło — widoczne pole (nie popup Magento)
        var passField = document.getElementById('pass');
        if (!widoczny(passField)) {
            passField = document.querySelector('input[name="login[password]"]');
        }
        if (!widoczny(passField)) {
            var candidates = document.querySelectorAll('input[type="password"]');
            passField = null;
            for (var pi = 0; pi < candidates.length; pi++) {
                if (widoczny(candidates[pi])) { passField = candidates[pi]; break; }
            }
        }
        // Na /customer/account/login bierz #pass nawet jeśli chwilowo „niewidoczne”
        if (!passField && (location.href || '').toLowerCase().indexOf('customer/account/login') >= 0) {
            passField = document.getElementById('pass') ||
                document.querySelector('input[name="login[password]"]') ||
                document.querySelector('input[type="password"]');
        }
        if (!passField) {
            window.isProcessingLogin = false;
            if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'haslo', sukces: false, info: 'PASS_FIELD_NOT_FOUND' });
            return;
        }
        if (!sklepikUstawWartosc(passField, $bezpieczny)) {
            window.isProcessingLogin = false;
            if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'haslo', sukces: false, info: 'PASSWORD_VALUE_NOT_SET' });
            return;
        }
        post('HASLO_WPISANE');

        // 2) Checkbox + czekanie na captcha (NIE klikaj zanim widget/token się załaduje)
        setTimeout(function() {
            zaznaczCheckbox();
            post('CHECKBOX_ZAZNACZONY');

            // 3) Magento: #send2 bywa „enabled” zanim reCAPTCHA wstawi token —
            //    czekamy min. ~2s, token/widget, najlepiej przejście disabled→enabled.
            var checkCount = 0;
            var sawBtnDisabled = false;
            var juzKliknieto = false;
            var trySubmit = setInterval(function() {
                checkCount++;
                var submitBtn = przyciskLogowania();
                if (submitBtn && (submitBtn.disabled || submitBtn.classList.contains('disabled') ||
                    submitBtn.getAttribute('aria-disabled') === 'true')) {
                    sawBtnDisabled = true;
                }
                var isBtnReady = przyciskGotowy(submitBtn);
                var hasToken = captchaTokenObecny();
                var hasWidget = captchaWidgetObecny();
                // Min. ~2s — invisible captcha zwykle ładuje się po polach
                if (checkCount < 8) {
                    if (checkCount === 4) post('CAPTCHA_GOTOWA_CZEKAM');
                    return;
                }
                var captchaOk = hasToken ||
                    (hasWidget && sawBtnDisabled && isBtnReady) ||
                    (hasWidget && isBtnReady && checkCount >= 12);
                if (!captchaOk || !isBtnReady || juzKliknieto) {
                    if (checkCount === 20 || checkCount === 60 || checkCount === 100) {
                        sklepikDiagHaslo();
                        post('CAPTCHA_GOTOWA_CZEKAM');
                    }
                    if (checkCount >= 120) {
                        clearInterval(trySubmit);
                        sklepikDiagHaslo();
                        window.isProcessingLogin = false;
                        if (window.SklepikPost) {
                            window.SklepikPost({ type: 'KROK', krok: 'haslo', sukces: false, info: 'LOGIN_BUTTON_DISABLED_TIMEOUT' });
                        }
                    }
                    return;
                }
                // Captcha + przycisk gotowe — klik raz, bez force wcześniej
                juzKliknieto = true;
                clearInterval(trySubmit);
                post('CAPTCHA_GOTOWA_CZEKAM');
                zaznaczCheckbox();
                setTimeout(function() {
                    zaznaczCheckbox();
                    var aktualnyBtn = przyciskLogowania();
                    if (!przyciskGotowy(aktualnyBtn)) {
                        window.isProcessingLogin = false;
                        if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'haslo', sukces: false, info: 'LOGIN_BUTTON_NOT_READY' });
                        return;
                    }
                    if (!sklepikKliknij(aktualnyBtn)) {
                        window.isProcessingLogin = false;
                        if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'haslo', sukces: false, info: 'LOGIN_CLICK_FAILED' });
                        return;
                    }
                    post('PRZYCISK_ZALOGUJ');
                    setTimeout(function() {
                        window.isProcessingLogin = false;
                        if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'haslo', sukces: true, info: 'LOGIN_CLICK_DISPATCHED' });
                    }, 400);
                }, 400);
            }, 250);
        }, 400);
    } catch (err) {
        window.isProcessingLogin = false;
        if (window.SklepikPost) window.SklepikPost({ type: 'KROK', krok: 'haslo', sukces: false, info: String(err.message) });
    }
})();
true;
""".trimIndent()
    }
}
