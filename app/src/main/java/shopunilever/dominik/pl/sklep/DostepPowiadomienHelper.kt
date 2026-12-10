package shopunilever.dominik.pl.sklep

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import shopunilever.dominik.pl.BuildConfig

/**
 * Flavor-agnostyczny dostęp do ustawień Notification Listener (main).
 * Klasa listenera istnieje WYŁĄCZNIE w src/play, więc main nie może jej
 * importować — sprawdzamy włączenie po nazwie komponentu w Secure settings.
 * W sideload helper zawsze zwraca false / nie otwiera (flaga false).
 */
object DostepPowiadomienHelper {

    private const val KOMPONENT_LISTENERA =
        "shopunilever.dominik.pl/shopunilever.dominik.pl.sklep.NasluchPowiadomienSms"

    /** Czy dostęp do powiadomień dla relay SMS jest włączony (tylko Play). */
    fun czyWlaczony(context: Context): Boolean {
        if (!BuildConfig.FEATURE_NOTIFICATION_SMS_RELAY) return false
        val wlaczony = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        val nasz = ComponentName.unflattenFromString(KOMPONENT_LISTENERA) ?: return false
        return wlaczony.split(':').any { czesc ->
            runCatching { ComponentName.unflattenFromString(czesc) == nasz }
                .getOrDefault(false)
        }
    }

    /** Intent do systemowych ustawień dostępu do powiadomień. */
    fun intentUstawien(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Bezpieczne otwarcie ustawień (Realme/OEM bywają kapryśne). False w sideload. */
    fun otworzUstawienia(context: Context): Boolean {
        if (!BuildConfig.FEATURE_NOTIFICATION_SMS_RELAY) return false
        val mozna = runCatching {
            context.packageManager.resolveActivity(
                intentUstawien(),
                PackageManager.MATCH_DEFAULT_ONLY
            ) != null
        }.getOrDefault(false)
        if (!mozna) return false
        return runCatching {
            context.startActivity(intentUstawien())
            true
        }.getOrDefault(false)
    }
}
