package com.urumi.app.models

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.urumi.app.MainActivity
import com.urumi.app.R
import com.urumi.app.UrumiApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Keeps the process alive while the model downloads. Stops as soon as the download ends. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private val manager get() = (application as UrumiApp).modelManager
    private val notifications get() = getSystemService(NotificationManager::class.java)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PAUSE) {
            manager.requestPause()
            if (job == null) stopSelf()
            return START_NOT_STICKY
        }
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Model download", NotificationManager.IMPORTANCE_LOW),
        )
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, ID, notification(0), type)
        if (job?.isActive != true) {
            job = scope.launch {
                val wakeLock = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "urumi:download")
                wakeLock.acquire(60 * 60 * 1000L)
                val updates = launch {
                    var last = -1
                    manager.state.collect { state ->
                        if (state is ModelState.Downloading && state.total > 0) {
                            val percent = (state.done * 100 / state.total).toInt()
                            if (percent != last) {
                                last = percent
                                notifications.notify(ID, notification(percent))
                            }
                        }
                    }
                }
                try {
                    manager.download()
                } finally {
                    updates.cancel()
                    if (wakeLock.isHeld) wakeLock.release()
                    ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    /** Android 15 limits how long data-sync services may run; pause cleanly when told to. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        manager.requestPause()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        manager.requestPause()
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(percent: Int): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val pause = PendingIntent.getService(
            this, 1, Intent(this, DownloadService::class.java).setAction(ACTION_PAUSE), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_urumi)
            .setContentTitle("Downloading AI Brain")
            .setContentText("$percent%")
            .setProgress(100, percent, percent == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Pause", pause)
            .build()
    }

    companion object {
        private const val CHANNEL = "model_download"
        private const val ID = 1
        private const val ACTION_PAUSE = "com.urumi.app.PAUSE"

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
    }
}
