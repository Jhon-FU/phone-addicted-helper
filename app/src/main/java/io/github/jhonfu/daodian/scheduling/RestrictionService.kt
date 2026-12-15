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
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

/** Runs only for the user-requested trial or an active daily interval, independently of the task. */
class RestrictionService : Service() {
    companion object {
        internal const val CHANNEL = "restriction_status"
        private const val NOTIFICATION = 2

        internal fun start(context: Context): Boolean = runCatching {
            context.startForegroundService(Intent(context, RestrictionService::class.java)) != null
        }.getOrDefault(false)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var work: Job? = null
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        work?.cancel()
        val monitor = engine.monitor
        try {
            val manager = requireNotNull(getSystemService(NotificationManager::class.java))
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "限制状态与测试", NotificationManager.IMPORTANCE_LOW)
                .apply { setSound(null, null); enableVibration(false) })
            val note = notification(monitor.session.value)
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else startForeground(NOTIFICATION, note)
        } catch (_: RuntimeException) {
            monitor.disconnected()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        monitor.connected()
        work = scope.launch {
            // A sticky restart has no intent. Never trust a previous start command or restore an old end time.
            if (!recalculate()) {
                finish(startId)
                return@launch
            }
            monitor.session.collectLatest { session ->
                if (session == null) {
                    finish(startId)
                    return@collectLatest
                }
                runCatching { getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION, notification(session)) }
                // Secondary boundary check independent of the activity, alarms and engine deadline.
                while (isActive) {
                    val remaining = session.until - System.currentTimeMillis()
                    if (remaining <= 0) {
                        if (!recalculate()) finish(startId)
                        else if (monitor.session.value == session) delay(1_000)
                        continue
                    }
                    if (session.testing) delay(remaining) else {
                        delay(minOf(remaining, 30_000L))
                        engine.verifyInteractive(session.id)
                    }
                }
            }
        }
        return START_STICKY
    }

    private suspend fun recalculate(): Boolean = withTimeoutOrNull(10_000L) {
        val result = CompletableDeferred<Boolean>()
        engine.submit(force = true) { result.complete(it == null) }
        result.await()
    } ?: false

    private fun finish(startId: Int) {
        if (stopSelfResult(startId)) {
            engine.monitor.disconnected()
            stopForeground(STOP_FOREGROUND_REMOVE)
            work?.cancel()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        engine.taskRemoved()
        super.onTaskRemoved(rootIntent)
    }

    internal fun notification(session: Session?): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val title = when {
            session == null -> "正在核对限制时段"
            session.waiting -> "白天测试倒计时"
            session.testing -> "白天测试中"
            else -> "已进入限制时段"
        }
        val detail = when {
            session == null -> "正在读取本机计划"
            !session.window && !session.media -> "退出和停播服务未连接，点按检查"
            !session.window -> "无障碍服务未连接，无法退出应用"
            !session.media -> "停播服务未连接，声音可能继续"
            session.waiting -> "请打开所选应用，保持视频播放"
            else -> {
                val end = Instant.ofEpochMilli(session.until).atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern(if (session.testing) "HH:mm:ss" else "HH:mm"))
                "$end 结束 · 正在检查前台应用和播放状态"
            }
        }
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.notification)
            .setContentTitle(title).setContentText(detail).setContentIntent(open)
            .setOnlyAlertOnce(true).setOngoing(true).setShowWhen(session?.testing == true)
            .apply {
                if (session?.testing == true) setWhen(session.until).setUsesChronometer(true).setChronometerCountDown(true)
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }.build()
    }

    override fun onDestroy() {
        scope.cancel()
        engine.monitor.disconnected()
        super.onDestroy()
    }
}
