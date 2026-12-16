package com.example.runtime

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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the PRoot-hosted OpenCode and Kilo Code CLI processes alive while the
 * app is in the background, and shows their status in an ongoing notification.
 */
class IdeService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var stateJob: Job? = null
    private var startJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        IdeRuntime.init(applicationContext)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                scope.launch {
                    IdeRuntime.stopServers()
                    ServiceCompat.stopForeground(this@IdeService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }

            else -> {
                startForegroundWith(buildNotification("Starting OpenCode & Kilo CLI…"))

                if (stateJob?.isActive != true) {
                    stateJob = scope.launch {
                        IdeRuntime.state.collect { st ->
                            runCatching {
                                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                                nm.notify(NOTIFICATION_ID, buildNotification(notificationText(st)))
                            }
                        }
                    }
                }

                if (startJob?.isActive != true) {
                    startJob = scope.launch {
                        IdeRuntime.startServers()
                        val st = IdeRuntime.state.value
                        if (!st.starting && !st.openCodeRunning && !st.kiloCliRunning) {
                            ServiceCompat.stopForeground(
                                this@IdeService,
                                ServiceCompat.STOP_FOREGROUND_REMOVE
                            )
                            stopSelf()
                        }
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stateJob?.cancel()
        startJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun startForegroundWith(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Omo Code servers",
                NotificationManager.IMPORTANCE_LOW
            )
            channel.description = "OpenCode and Kilo Code CLI server status"
            nm.createNotificationChannel(channel)
        }
    }

    private fun notificationText(st: IdeRuntimeState): String = buildString {
        when {
            st.setupActive -> {
                append("Setting up Ubuntu runtime")
                if (st.setupMessage.isNotBlank()) {
                    append(": ").append(st.setupMessage.take(70))
                }
            }
            st.starting -> append("Starting OpenCode & Kilo CLI…")
            else -> {
                append("OpenCode: ").append(if (st.openCodeRunning) "running" else "stopped")
                append(" · Kilo CLI: ").append(if (st.kiloCliRunning) "running" else "stopped")
                st.lastError?.takeIf { it.isNotBlank() }?.let {
                    append(" · ").append(it.take(50))
                }
            }
        }
    }

    private fun buildNotification(text: String): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Omo Code")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    companion object {
        const val ACTION_START = "com.example.runtime.action.START"
        const val ACTION_STOP = "com.example.runtime.action.STOP"
        private const val CHANNEL_ID = "omo_code_servers"
        private const val NOTIFICATION_ID = 2001
    }
}
