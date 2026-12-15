package io.github.jhonfu.testplayer

import android.app.Activity
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.sin

/** Disposable local player. Its tone and session deliberately survive a trip to the launcher. */
class PlayerActivity : Activity() {
    private lateinit var track: AudioTrack
    private lateinit var session: MediaSession
    private lateinit var status: TextView
    private var requests = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val rate = 16000
        val samples = ShortArray(rate) { (800 * sin(it * 2 * Math.PI * 440 / rate)).toInt().toShort() }
        track = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).build()).setAudioFormat(AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()).setBufferSizeInBytes(rate * 2)
            .setTransferMode(AudioTrack.MODE_STATIC).build()
        track.write(samples, 0, samples.size)
        track.setLoopPoints(0, samples.size, -1)
        status = TextView(this).apply { textSize = 18f; gravity = Gravity.CENTER }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(status)
            addView(Button(context).apply { text = "开始或恢复测试音"; setOnClickListener { play(true) } })
            addView(Button(context).apply { text = "暂停"; setOnClickListener { play(false) } })
            addView(Button(context).apply { text = "新建会话并播放"; setOnClickListener { newSession(); play(true) } })
        })
        newSession()
        play(false)
    }

    private fun newSession() {
        if (::session.isInitialized) session.release()
        session = MediaSession(this, "DaodianTestPlayer").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPause() { requests++; play(false) }
                override fun onStop() { requests++; play(false) }
                override fun onPlay() { play(true) }
            })
            isActive = true
        }
    }

    private fun play(playing: Boolean) {
        if (playing) track.play() else if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
        val code = if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        session.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP).setState(code, 0, if (playing) 1f else 0f).build())
        status.text = listOf(if (playing) "正在播放" else "已暂停", "收到暂停或停止请求 $requests 次").joinToString("\n")
    }

    override fun onDestroy() {
        session.release()
        track.release()
        super.onDestroy()
    }
}
