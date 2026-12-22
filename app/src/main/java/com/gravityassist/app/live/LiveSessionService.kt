package com.gravityassist.app.live

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.gravityassist.app.GravityAssistApp
import com.gravityassist.app.ui.AssistantOverlayActivity

/** Keeps the microphone available while a live conversation runs over other apps, with a Stop button. */
class LiveSessionService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val session = (application as GravityAssistApp).liveSession
        if (intent?.action == ACTION_STOP) {
            session.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        // Android requires this call after every start, even if the session has already ended.
        val inForeground = runCatching { goForeground() }.isSuccess
        if (!inForeground || !session.uiState.value.isActive) stopSelf()
        return START_NOT_STICKY
    }

    private fun goForeground() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Jarvis live conversation", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, AssistantOverlayActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, LiveSessionService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Jarvis is live")
            .setContentText("The microphone is on. Tap to open Jarvis.")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "jarvis_live_session"
        private const val NOTIFICATION_ID = 4044
        private const val ACTION_STOP = "com.gravityassist.app.action.LIVE_STOP"

        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, LiveSessionService::class.java)) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LiveSessionService::class.java))
        }
    }
}
