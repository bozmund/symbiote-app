package hr.bozmund.symbiote

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** FCM carries only a pending-dialog pointer. Chat content stays on Mony. */
class SymbioteMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        PushRegistration.register(applicationContext, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        if (message.data["kind"] != "pi-question") return
        val session = message.data["session"]?.takeIf { it.isNotBlank() } ?: return
        PendingOpen.store(applicationContext, session)
        PushNotification.show(applicationContext, session)
    }
}

object PushRegistration {
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).build()

    fun refresh(context: Context, base: String, bridgeToken: String) {
        if (base.isBlank() || bridgeToken.isBlank()) return
        runCatching {
            FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                register(context, token, base, bridgeToken)
            }
        }
    }

    fun register(context: Context, fcmToken: String) {
        val settings = SettingsStore.getInstance(context)
        register(context, fcmToken, settings.piBaseFlow.value, settings.piTokenFlow.value)
    }

    private fun register(context: Context, fcmToken: String, base: String, bridgeToken: String) {
        if (base.isBlank() || bridgeToken.isBlank()) return
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                val body = JSONObject()
                    .put("token", fcmToken)
                    .put("device", Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID))
                    .toString()
                    .toRequestBody("application/json".toMediaType())
                val request = Request.Builder()
                    .url(base.trimEnd('/') + "/push/devices")
                    .header("Authorization", "Bearer $bridgeToken")
                    .post(body)
                    .build()
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IllegalStateException("push registration HTTP ${response.code}")
                }
            }
        }
    }
}

object PushNotification {
    private const val CHANNEL = "symbiote-questions"

    fun show(context: Context, session: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Symbiote questions", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "When Pi needs your decision or input"
                },
            )
        }
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_SESSION, session)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(
            context,
            session.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            session.hashCode(),
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Symbiote needs your input")
                .setContentText("Tap to open the pending Pi question")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build(),
        )
    }
}
