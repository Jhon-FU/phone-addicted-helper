package io.github.jhonfu.daodian.scheduling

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
import io.github.jhonfu.daodian.MainActivity
import io.github.jhonfu.daodian.R
import io.github.jhonfu.daodian.engine
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/** User-initiated countdown and initial verification only. Never started by an alarm or at boot. */
class TrialCountdown : Service() {
    companion object {
        internal const val CHANNEL = "trial_countdown"
        private const val NOTIFICATION = 2
        private const val START = "start"

        fun start(context: Context, start: Long): Boolean = runCatching {
            context.startForegroundService(Intent(context, TrialCountdown::class.java).putExtra(START, start)) != null
        }.getOrDefault(false)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var work: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        work?.cancel()
        val start = intent?.getLongExtra(START, -1L) ?: -1L
        try {
            val manager = requireNotNull(getSystemService(NotificationManager::class.java))
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "白天测试", NotificationManager.IMPORTANCE_LOW)
                .apply { setSound(null, null); enableVibration(false) })
            val notification = buildNotification(start, false)
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
            } else startForeground(NOTIFICATION, notification)
        } catch (_: RuntimeException) {
            // The independent alarm and engine deadline remain scheduled.
            engine.countdownFailed(start)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        work = scope.launch {
            withTimeoutOrNull(75_000L) {
                val check = launch {
                    delay((start - System.currentTimeMillis() + 400).coerceAtLeast(0))
                    val trial = engine.state.value?.test
                    if (trial?.start == start && trial.observedAt == null) engine.submit(force = true)
                }
                // State changes also stop this service immediately on cancellation or preemption.
                val states = engine.state.filterNotNull()
                val observed = states.first { state ->
                    val trial = state.test
                    trial == null || trial.start != start || trial.observedAt != null
                }
                check.cancel()
                if (observed.test?.start == start) {
                    runCatching {
                        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION, buildNotification(start, true))
                    }
                    withTimeoutOrNull(10_000L) { states.first { it.test?.start != start } }
                }
            }
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(start: Long, running: Boolean): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.notification)
            .setContentTitle(if (running) "白天测试已开始" else "白天测试倒计时")
            .setContentText(if (running) "正在核对前台退出和媒体暂停" else "请打开所选应用，保持视频播放")
            .setContentIntent(open).setOnlyAlertOnce(true).setOngoing(true)
            .setWhen(start).setShowWhen(!running).setUsesChronometer(!running).setChronometerCountDown(!running)
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
            .build()
    }

    override fun onTimeout(startId: Int) = stopSelf(startId)
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf(startId)

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
