package shopunilever.dominik.pl.dane

import android.content.Context
import androidx.core.content.edit

/**
 * Motyw Magento w WebView sklepu.
 * Domyślnie jasny; wybór użytkownika zapamiętany między sesjami.
 */
object PreferencjeMotywuSklepu {
    private const val PREFS = "sklep_motyw_v1"
    private const val K_CIEMNY = "ciemny_motyw"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** false = jasny (domyślnie), true = ciemny. */
    fun czyCiemny(context: Context): Boolean =
        prefs(context).getBoolean(K_CIEMNY, false)

    fun ustawCiemny(context: Context, ciemny: Boolean) {
        prefs(context).edit { putBoolean(K_CIEMNY, ciemny) }
    }
}
