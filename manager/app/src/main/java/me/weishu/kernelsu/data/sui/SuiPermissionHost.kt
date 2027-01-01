package me.weishu.kernelsu.data.sui

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import moe.shizuku.server.IShizukuApplication

data class SuiPermissionRequest(
    val uid: Int,
    val pid: Int,
    val packageName: String,
    val requestCode: Int,
)

/** The answers the manager can send back, in Sui's own vocabulary. */
enum class SuiPermissionDecision(val allowed: Boolean, val shell: Boolean, val onetime: Boolean) {
    ALLOW_ROOT(allowed = true, shell = false, onetime = false),
    ALLOW_SHELL(allowed = true, shell = true, onetime = false),
    ALLOW_ONCE(allowed = true, shell = false, onetime = true),
    DENY(allowed = false, shell = false, onetime = false),
    DISMISS(allowed = false, shell = false, onetime = true),
}

/**
 * Hosts Sui's permission prompts. Sui used to render these inside SystemUI; FinaSU is the
 * registered manager now, so the requests arrive here and the answer goes back through the
 * same management channel.
 */
object SuiPermissionHost {
    private const val TAG = "SuiManagement"
    private const val API_VERSION = 13
    private const val PACKAGE_NAME = "me.yuki.fina"

    private const val KEY_PACKAGE_NAME = "shizuku:attach-package-name"
    private const val KEY_API_VERSION = "shizuku:attach-api-version"
    private const val KEY_HANDOFF = "shizuku:attach-supports-server-binder-handoff"
    private const val KEY_ALLOWED = "shizuku:request-permission-reply-allowed"
    private const val KEY_ONETIME = "shizuku:request-permission-reply-is-onetime"
    private const val KEY_SHELL = "shizuku:request-permission-reply-is-shell"
    private const val CHANNEL_ID = "sui_permission_requests"

    private val _pending = MutableStateFlow<SuiPermissionRequest?>(null)
    val pending: StateFlow<SuiPermissionRequest?> = _pending.asStateFlow()

    /** Unanswered requests in arrival order; the first one is [pending]. */
    private val queue = mutableListOf<SuiPermissionRequest>()

    private var registered = false
    private var appContext: Context? = null

    /** Called from the application so background requests can notify before any screen opens. */
    fun attach(context: Context) {
        appContext = context.applicationContext
    }

    /** Remembers an application context so background requests can raise a notification. */
    fun register(context: Context): Boolean {
        attach(context)
        return register()
    }

    /** Registers this app as the host Sui asks for confirmation; safe to call repeatedly. */
    fun register(): Boolean {
        if (registered) return true
        val service = SuiBridge.service() ?: return false
        return try {
            service.attachApplication(
                application,
                Bundle().apply {
                    putString(KEY_PACKAGE_NAME, PACKAGE_NAME)
                    putInt(KEY_API_VERSION, API_VERSION)
                    putBoolean(KEY_HANDOFF, false)
                },
            )
            registered = true
            Log.i(TAG, "registered as the Sui permission host")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "cannot register as the Sui permission host: $t")
            false
        }
    }

    /** Waits behind other apps' requests; a newer request from the same app replaces its older one. */
    @Synchronized
    private fun enqueue(request: SuiPermissionRequest) {
        val previous = queue.firstOrNull()
        val index = queue.indexOfFirst { it.uid == request.uid && it.packageName == request.packageName }
        if (index < 0) queue += request else queue[index] = request
        val head = queue.first()
        _pending.value = head
        if (head !== previous) appContext?.let { postNotification(it, head) }
    }

    @Synchronized
    private fun dequeue(request: SuiPermissionRequest): Boolean {
        val wasHead = queue.firstOrNull() == request
        if (!queue.remove(request)) return false
        val head = queue.firstOrNull()
        _pending.value = head
        if (wasHead) appContext?.let { context ->
            cancelNotification(context, request)
            head?.let { postNotification(context, it) }
        }
        return true
    }

    /** Answers [request] and shows the next one; a no-op when it is no longer waiting. */
    fun reply(request: SuiPermissionRequest, decision: SuiPermissionDecision) {
        if (!dequeue(request)) return
        Log.i(
            TAG,
            "answering ${request.packageName}: allowed=${decision.allowed} " +
                "shell=${decision.shell} onetime=${decision.onetime}",
        )
        try {
            SuiBridge.service()?.dispatchPermissionConfirmationResult(
                request.uid,
                request.pid,
                request.requestCode,
                Bundle().apply {
                    putBoolean(KEY_ALLOWED, decision.allowed)
                    putBoolean(KEY_ONETIME, decision.onetime)
                    putBoolean(KEY_SHELL, decision.shell)
                },
            )
        } catch (t: Throwable) {
            Log.w(TAG, "cannot deliver the permission answer: $t")
        }
    }

    /** Used when the app is not in front, because Android blocks background activity starts. */
    fun postNotification(context: Context, request: SuiPermissionRequest) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!notificationsEnabled(context)) {
            // Without the grant the prompt still waits in the app; only the heads-up is lost.
            Log.i(TAG, "notifications are disabled; the Sui prompt is kept in the app")
            return
        }
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Sui", NotificationManager.IMPORTANCE_HIGH),
        )
        val intent = Intent(context, Class.forName("me.weishu.kernelsu.ui.MainActivity"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pending = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Sui")
            .setContentText(request.packageName)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        try {
            manager.notify(request.uid, notification)
        } catch (t: Throwable) {
            Log.w(TAG, "cannot post the Sui request notification: $t")
        }
    }

    private fun cancelNotification(context: Context, request: SuiPermissionRequest) {
        try {
            context.getSystemService(NotificationManager::class.java)?.cancel(request.uid)
        } catch (t: Throwable) {
            Log.w(TAG, "cannot cancel the Sui request notification: $t")
        }
    }

    fun notificationsEnabled(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true

    /** Verification hook: lets a debug launch show the prompt without a requesting app. */
    fun fake(packageName: String, pid: Int = 0, requestCode: Int = 1) {
        enqueue(SuiPermissionRequest(10547, pid, packageName, requestCode))
    }

    private val application = object : IShizukuApplication.Stub() {
        override fun bindApplication(data: Bundle?) = Unit

        override fun dispatchRequestPermissionResult(requestCode: Int, data: Bundle?) = Unit

        override fun showPermissionConfirmation(
            requestUid: Int,
            requestPid: Int,
            requestPackageName: String?,
            requestCode: Int,
        ) {
            Log.i(TAG, "permission request from ${requestPackageName.orEmpty()} (uid=$requestUid)")
            val request = SuiPermissionRequest(
                uid = requestUid,
                pid = requestPid,
                packageName = requestPackageName.orEmpty(),
                requestCode = requestCode,
            )
            enqueue(request)
        }

        override fun dispatchServerBinder(
            binder: IBinder?,
            packageName: String?,
            generation: Long,
        ): Boolean = false
    }
}
