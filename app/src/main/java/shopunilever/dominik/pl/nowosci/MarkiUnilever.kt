package shopunilever.dominik.pl.nowosci

import java.util.Locale

/**
 * Rozpoznawanie marek Unilever z nazwy produktu.
 * Magento często nie podaje data-brand — wcześniej brano pierwsze słowo
 * („Żel”, „Sos”, „Nawilżający”), co psuło filtry.
 */
object MarkiUnilever {

    /** Od najdłuższych — żeby „Ben & Jerry's” wygrało z „Ben”. */
    private val ZNANE = listOf(
        "Love Beauty and Planet",
        "Seventh Generation",
        "Ben & Jerry's",
        "Ben&Jerry's",
        "Carte d'Or",
        "Carte D'Or",
        "Hellmann's",
        "Hellmanns",
        "Coccolino",
        "Domestos",
        "Tresemmé",
        "Tresemme",
        "Timotei",
        "Sunsilk",
        "Vaseline",
        "Rexona",
        "Signal",
        "Zendium",
        "Mentadent",
        "Prodent",
        "Closeup",
        "Close Up",
        "Lifebuoy",
        "Magnum",
        "Algida",
        "Cornetto",
        "Viennetta",
        "Solero",
        "Breyers",
        "Lipton",
        "Knorr",
        "Dove",
        "AXE",
        "Axe",
        "Lynx",
        "Cif",
        "Vim",
        "Surf",
        "Skip",
        "OMO",
        "Lux",
        "Pond's",
        "Ponds",
        "Simple",
        "Maille",
        "Amora",
        "Calvé",
        "Calve",
        "Becel",
        "Flora",
        "Rama",
        "Kasia",
        "Delma",
        "Saga",
        "Clear",
        "Organics",
        "Domol",
        "Cillit",
        "Svelto"
    ).sortedByDescending { it.length }

    private val STOP = setOf(
        "żel", "zel", "sos", "krem", "pasta", "spray", "pianka", "balsam",
        "dezodorant", "antyperspirant", "zestaw", "nawilżający", "nawilzajacy",
        "odżywka", "odzywka", "szampon", "płyn", "plyn", "kapsułki", "kapsulki",
        "tabletki", "proszek", "wkład", "wklad", "wkłady", "wklady", "woda",
        "perfumowana", "toaletowa", "mydło", "mydlo", "chusteczki", "płatki",
        "platki", "maska", "serum", "olejek", "emulsja", "mleczko", "tonik",
        "peeling", "scrub", "roll-on", "stick", "body", "wash", "shower",
        "fresh", "soft", "care", "men", "women", "dzieci", "baby", "new",
        "nowość", "nowosc", "hit", "promo", "opakowanie", "zapas", "duo",
        "trio", "multi", "ultra", "extra", "max", "plus", "original", "classic"
    )

    fun kanoniczna(nazwaMarki: String): String {
        val n = nazwaMarki.trim()
        if (n.isBlank()) return ""
        val lower = n.lowercase(Locale.getDefault())
        return when (lower) {
            "axe", "lynx" -> "AXE"
            "hellmanns", "hellmann's" -> "Hellmann's"
            "ben&jerry's", "ben & jerry's" -> "Ben & Jerry's"
            "carte d'or", "carte d’or" -> "Carte d'Or"
            "ponds", "pond's" -> "Pond's"
            "tresemme", "tresemmé" -> "Tresemmé"
            "calve", "calvé" -> "Calvé"
            "close up", "closeup" -> "Closeup"
            else -> n.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
            }
        }
    }

    /**
     * @param markaSurowa wartość z Magento / Firebase (może być śmieciem)
     * @param nazwaProduktu pełna nazwa do wyszukania marki
     */
    fun rozpoznaj(markaSurowa: String, nazwaProduktu: String): String {
        val hay = "$markaSurowa $nazwaProduktu"
            .trim()
            .replace('\u2019', '\'')
            .replace('\u2018', '\'')
            .replace('\u00A0', ' ')
            .replace("\u200B", "")
        if (hay.isBlank()) return ""

        for (kandydat in ZNANE) {
            if (hay.contains(kandydat, ignoreCase = true)) {
                return kanoniczna(kandydat)
            }
        }

        val raw = markaSurowa.trim()
        if (raw.length >= 3 && !jestStopWord(raw) && wygladaNaMarke(raw)) {
            return kanoniczna(raw)
        }

        return ""
    }

    fun filtrujListe(marki: Iterable<String>): List<String> =
        marki
            .map { rozpoznaj(it, it) }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase(Locale.getDefault()) }
            .sortedBy { it.lowercase(Locale.getDefault()) }

    private fun jestStopWord(s: String): Boolean =
        s.lowercase(Locale.getDefault()) in STOP

    private fun wygladaNaMarke(s: String): Boolean {
        if (s.any { it.isDigit() }) return false
        if (s.length > 28) return false
        val litery = s.count { it.isLetter() }
        return litery >= 3
    }
}
