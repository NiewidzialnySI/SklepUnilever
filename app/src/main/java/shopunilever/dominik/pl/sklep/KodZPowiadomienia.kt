package shopunilever.dominik.pl.sklep

import android.app.Notification
import android.os.Bundle

/**
 * Wyodrębnianie kodu SMS z powiadomienia aplikacji Wiadomości.
 *
 * Powód istnienia: powiadomienia SMS na nowoczesnym Androidzie (w tym
 * ColorOS/Realme) używają MessagingStyle — treść wiadomości NIE jest w
 * `EXTRA_TEXT` (tam bywa „1 nowa wiadomość”), tylko w:
 * - `EXTRA_MESSAGES` (każda wiadomość: pole "text" + nadawca w "sender" Person),
 * - `EXTRA_BIG_TEXT` (rozwinięte powiadomienie),
 * - `EXTRA_TEXT_LINES` (linie BigTextStyle).
 * Nadawca (np. MarketUL) jest zwykle w `EXTRA_TITLE` (tytuł konwersacji)
 * albo w nazwie Person nadawcy wiadomości.
 *
 * Zasady (fail-closed):
 * - kod jest akceptowany tylko, gdy nadawca to sklep ([NasluchSms.czyNadawcaSklepu]),
 * - gdy nadawca jest nieznany, akceptujemy wyłącznie mocny format `KOD: 123456`
 *   (WZORZEC_KODU_SKLEPU) — sama liczba w cudzym powiadomieniu nie wystarczy,
 * - pełna treść nigdy nie wychodzi poza tę funkcję; zwracany jest tylko kod.
 */
object KodZPowiadomienia {

    /** Wynik parsowania: kod + czy nadawca został potwierdzony jako sklep. */
    data class Wynik(val kod: String, val czyOdSklepu: Boolean)

    private fun tekst(extras: Bundle, klucz: String): String =
        extras.getCharSequence(klucz)?.toString().orEmpty()

    /**
     * Parsuje extras powiadomienia. Zwraca null, gdy nie ma wiarygodnego kodu.
     * [czyOdSklepu] = true tylko przy potwierdzeniu nadawcy MarketUL.
     */
    fun parsuj(extras: Bundle): Wynik? {
        val tytul = tekst(extras, Notification.EXTRA_TITLE)
        val czyTytulSklepu = NasluchSms.czyNadawcaSklepu(tytul)

        // 1) MessagingStyle: EXTRA_MESSAGES — Bundle[] z polami text/sender/timestamp.
        val wiadomosci = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (wiadomosci != null) {
            for (el in wiadomosci.reversedArray()) {
                val b = el as? Bundle ?: continue
                val tresc = tekst(b, "text")
                if (tresc.isBlank()) continue
                val nadawca = tekst(b, "sender")
                val odSklepu = czyTytulSklepu || NasluchSms.czyNadawcaSklepu(nadawca)
                znajdzKod(tresc, odSklepu)?.let { return Wynik(it, odSklepu) }
            }
        }

        // 2) Rozwinięte teksty: BIG_TEXT, TEXT_LINES, TEXT.
        val kandydaci = buildList {
            add(tekst(extras, Notification.EXTRA_BIG_TEXT))
            val linie = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            if (linie != null) linie.forEach { add(it?.toString().orEmpty()) }
            add(tekst(extras, Notification.EXTRA_TEXT))
            add(tekst(extras, Notification.EXTRA_SUB_TEXT))
        }
        for (tresc in kandydaci) {
            if (tresc.isBlank()) continue
            val odSklepu = czyTytulSklepu || NasluchSms.czyNadawcaSklepu(tresc)
            znajdzKod(tresc, odSklepu)?.let { return Wynik(it, odSklepu) }
        }
        return null
    }

    private fun znajdzKod(tresc: String, czyOdSklepu: Boolean): String? =
        kodZTresci(tresc, czyOdSklepu)

    /**
     * Czysta logika (testowalna na JVM): mocny format `KOD: ######` jest
     * akceptowany zawsze; fallback „Twój kod to …” tylko od nadawcy sklepu.
     */
    fun kodZTresci(tresc: String, czyOdSklepu: Boolean): String? {
        val kod = NasluchSms.wyciagnijKod(tresc) ?: return null
        return if (NasluchSms.czyMocnyFormatKodu(tresc) || czyOdSklepu) kod else null
    }

    /**
     * Czysta logika wyboru kandydata (testowalna na JVM): szuka od najnowszej
     * wiadomości; nadawca sklepu potwierdzany po tytule konwersacji i/lub
     * nazwie nadawcy wiadomości. Zwraca pierwszy wiarygodny kod.
     */
    fun wybierz(
        tytul: String,
        wiadomosci: List<Pair<String, String>>, // (nadawca, treść) — od najstarszej
        bigText: String,
        linie: List<String>,
        tekst: String
    ): Wynik? {
        val czyTytulSklepu = NasluchSms.czyNadawcaSklepu(tytul)
        for ((nadawca, tresc) in wiadomosci.asReversed()) {
            if (tresc.isBlank()) continue
            val odSklepu = czyTytulSklepu || NasluchSms.czyNadawcaSklepu(nadawca)
            kodZTresci(tresc, odSklepu)?.let { return Wynik(it, odSklepu) }
        }
        val kandydaci = buildList {
            add(bigText)
            addAll(linie)
            add(tekst)
        }
        for (tresc in kandydaci) {
            if (tresc.isBlank()) continue
            val odSklepu = czyTytulSklepu || NasluchSms.czyNadawcaSklepu(tresc)
            kodZTresci(tresc, odSklepu)?.let { return Wynik(it, odSklepu) }
        }
        return null
    }
}
