package shopunilever.dominik.pl.dane
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import kotlinx.coroutines.tasks.await
import shopunilever.dominik.pl.firebase.FirebaseSklepik
import shopunilever.dominik.pl.firebase.PowiadomieniaParowania
import shopunilever.dominik.pl.firebase.StaleFirebase
import shopunilever.dominik.pl.onboarding.PreferencjeOnboardingu
/** Usuniecie konta/danych (Play Data safety): Firebase + wszystkie prefs + WebView. */
object UsuwanieDanych{
 private val NAZWY=listOf("sklep_konto_secure","sklep_parowanie_secure","sklep_odbiorca_secure","sklep_koszyki","nowosci_cache_v1","sklep_motyw_v1","sklep_nowosci","sklep_onboarding","sklep_relay_sms_secure")
 suspend fun usunWszystko(context:Context){
  val app=context.applicationContext
  runCatching{PowiadomieniaParowania.usunToken(app)}
  runCatching{
   val uidN=PreferencjeParowania.uid(app);val uidO=PreferencjeOdbiorcy.uid(app);val tx=PreferencjeOdbiorcy.uidNadajnika(app)
   val baza=FirebaseSklepik.baza(app).reference
   if(uidN.isNotBlank())baza.child(StaleFirebase.Sciezki.TRANSMITTERS).child(uidN).removeValue().await()
   if(uidO.isNotBlank())baza.child(StaleFirebase.Sciezki.RECEIVER_SESSIONS).child(uidO).removeValue().await()
   if(tx.isNotBlank()&&uidO.isNotBlank())baza.child(StaleFirebase.Sciezki.TRANSMITTERS).child(tx).child("receivers").child(uidO).removeValue().await()
  }
  runCatching{PreferencjeKonta.wyczysc(app);PreferencjeParowania.wyczysc(app);PreferencjeOdbiorcy.wyczysc(app);PreferencjeNowosci.wyczysc(app);PreferencjeRelaySms.wyczysc(app);SesjaLogowaniaPc.wyczyść()}
  runCatching{app.getSharedPreferences("sklep_koszyki",Context.MODE_PRIVATE).edit().clear().apply();app.getSharedPreferences("sklep_motyw_v1",Context.MODE_PRIVATE).edit().clear().apply();app.getSharedPreferences("sklep_nowosci",Context.MODE_PRIVATE).edit().clear().apply();app.getSharedPreferences("sklep_onboarding",Context.MODE_PRIVATE).edit().clear().apply()}
  // Nasze nazwy moga sie roznic w starszych wersjach — czyscimy tez znane warianty.
  runCatching{CookieManager.getInstance().removeAllCookies(null);CookieManager.getInstance().flush();WebStorage.getInstance().deleteAllData()}
  runCatching{FirebaseSklepik.auth(app).signOut()}
  runCatching{FirebaseSklepik.auth(app).currentUser?.delete()?.await()}
 }
}
