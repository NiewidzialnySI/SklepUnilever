package shopunilever.dominik.pl.firebase
import android.content.Context
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import shopunilever.dominik.pl.dane.PreferencjeOdbiorcy
import shopunilever.dominik.pl.dane.PreferencjeParowania
/** FCM: odbiera push o prosbach parowania/loginu. Token zapisywany w RTDB. */
class SerwisFcmParowania:FirebaseMessagingService(){
 private val zakres=CoroutineScope(SupervisorJob()+Dispatchers.IO)
 override fun onNewToken(token:String){super.onNewToken(token);zakres.launch{PowiadomieniaParowania.zapiszToken(applicationContext,token)}}
 override fun onMessageReceived(msg:RemoteMessage){super.onMessageReceived(msg);val d=msg.data;val t=d["tytul"]?:msg.notification?.title;val b=d["tresc"]?:msg.notification?.body;if(!t.isNullOrBlank()||!b.isNullOrBlank()){PowiadomieniaParowania.pokazZData(this,t.orEmpty(),b.orEmpty(),d["kotwica"]?:d["prosbaId"].orEmpty())}}
}
object RejestracjaFcm{
 suspend fun zarejestruj(context:Context){runCatching{val tok=FirebaseMessaging.getInstance().token.await();if(tok.isNotBlank())PowiadomieniaParowania.zapiszToken(context.applicationContext,tok)}}
}
