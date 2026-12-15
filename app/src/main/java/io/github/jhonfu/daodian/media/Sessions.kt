package io.github.jhonfu.daodian.media

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import io.github.jhonfu.daodian.domain.*
import io.github.jhonfu.daodian.engine

class ListenerService : NotificationListenerService() {
    override fun onListenerConnected() = engine.connected(this)
    override fun onListenerDisconnected() {
        engine.disconnected(this)
        runCatching { requestRebind(ComponentName(this, ListenerService::class.java)) }
    }
    override fun onDestroy() {
        engine.disconnected(this)
        super.onDestroy()
    }
}

/** All entries and callbacks belong to the main looper. Each token has an independent budget. */
class Sessions(
    context: Context,
    private val allowed: (String, String) -> Boolean,
    private val report: (String, String, Outcome) -> Unit,
) {
    private val manager = requireNotNull(context.getSystemService(MediaSessionManager::class.java))
    private val component = ComponentName(context, ListenerService::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val entries = mutableMapOf<MediaSession.Token, Entry>()
    private var current: Restriction? = null
    private val listener = MediaSessionManager.OnActiveSessionsChangedListener { scan() }

    fun bind(rule: Restriction?) {
        if (current == rule) return
        clear()
        current = rule ?: return
        try {
            manager.addOnActiveSessionsChangedListener(listener, component, handler)
            scan()
        } catch (_: RuntimeException) { denied(rule) }
    }

    private fun denied(rule: Restriction) {
        clear()
        rule.packages.forEach { report(rule.id, it, Outcome.DENIED) }
    }

    private fun clear() {
        current = null
        handler.removeCallbacksAndMessages(null)
        runCatching { manager.removeOnActiveSessionsChangedListener(listener) }
        entries.values.forEach { it.close() }
        entries.clear()
    }

    // A transient binder failure clears the registration. A later scan alone would
    // then be a no-op until the user next opened the activity.
    fun refresh(rule: Restriction) {
        if (current == rule) scan() else bind(rule)
    }

    private fun scan() {
        val rule = current ?: return
        val sessions = try {
            manager.getActiveSessions(component).filter { it.packageName in rule.packages }
                .associateBy { it.sessionToken }
        } catch (_: RuntimeException) { return denied(rule) }
        (entries.keys - sessions.keys).forEach { entries.remove(it)?.close() }
        for ((token, controller) in sessions) {
            runCatching {
                val entry = entries[token] ?: Entry(controller, rule.id).also {
                    controller.registerCallback(it, handler)
                    entries[token] = it
                    it.recheck()
                }
                entry.read()
            }.onFailure { report(rule.id, controller.packageName, Outcome.UNKNOWN) }
        }
        rule.packages.forEach { summarize(rule.id, it) }
    }

    // A paused secondary session must not conceal another session that ignored our command.
    private fun summarize(id: String, pkg: String) {
        val results = entries.values.filter { it.pkg == pkg }.mapNotNull { it.lastResult }
        val worst = results.maxByOrNull {
            when (it) {
                Outcome.DENIED -> 6
                Outcome.UNRESPONSIVE -> 5
                Outcome.PENDING -> 4
                Outcome.UNKNOWN -> 3
                Outcome.WAITING -> 2
                Outcome.UNAVAILABLE -> 1
                Outcome.IDLE -> 0
            }
        }
        report(id, pkg, worst ?: Outcome.UNAVAILABLE)
    }

    private inner class Entry(val controller: MediaController, val id: String) : MediaController.Callback() {
        val guard = PlaybackGuard()
        val pkg = controller.packageName
        val token = controller.sessionToken
        private val sample = Runnable { read() }
        private var lastState: Int? = null
        var lastResult: Outcome? = null
            private set
        fun recheck() {
            handler.removeCallbacks(sample)
            handler.postDelayed(sample, 300)
            handler.postDelayed(sample, 1050)
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            if (entries[token] !== this) return
            // Do not lose a very short pause followed by resume between binder callbacks.
            if (state?.state == PlaybackState.STATE_PAUSED || state?.state == PlaybackState.STATE_STOPPED) {
                guard.inspect(Sample(Playback.IDLE), SystemClock.elapsedRealtime())
            }
            read()
        }
        override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) = read()
        override fun onSessionDestroyed() {
            if (entries[token] !== this) return
            entries.remove(token)
            close()
            summarize(id, pkg)
        }
        fun close() {
            handler.removeCallbacks(sample)
            runCatching { controller.unregisterCallback(this) }
        }
        private fun local() = controller.playbackInfo?.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL

        fun read() {
            val rule = current ?: return
            if (entries[token] !== this || id != rule.id) return
            try {
                if (!matches(pkg, local(), rule.packages)) {
                    publish(Outcome.UNAVAILABLE)
                    return
                }
                val status = controller.playbackState
                if (lastState != status?.state) {
                    lastState = status?.state
                    recheck()
                }
                val state = when (status?.state) {
                    PlaybackState.STATE_PLAYING, PlaybackState.STATE_FAST_FORWARDING,
                    PlaybackState.STATE_REWINDING -> Playback.PLAYING
                    PlaybackState.STATE_PAUSED, PlaybackState.STATE_STOPPED -> Playback.IDLE
                    PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING -> Playback.TRANSITION
                    else -> Playback.UNKNOWN
                }
                val actions = status?.actions ?: 0L
                val step = guard.inspect(Sample(state, actions and PlaybackState.ACTION_PAUSE != 0L,
                    actions and PlaybackState.ACTION_STOP != 0L), SystemClock.elapsedRealtime()) {
                    local() && allowed(id, pkg)
                }
                val command = step.command
                if (command != null) {
                    when (command) {
                        Transport.PAUSE -> controller.transportControls.pause()
                        Transport.STOP -> controller.transportControls.stop()
                    }
                    recheck()
                }
                publish(step.outcome)
            } catch (_: SecurityException) { publish(Outcome.DENIED) }
            catch (_: RuntimeException) { publish(Outcome.UNKNOWN) }
        }

        private fun publish(value: Outcome) {
            if (lastResult == value) return
            lastResult = value
            summarize(id, pkg)
        }
    }
}
