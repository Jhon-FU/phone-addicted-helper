package io.github.jhonfu.daodian

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import io.github.jhonfu.daodian.enforcement.Engine
import io.github.jhonfu.daodian.scheduling.RecoveryReceiver

val Context.engine: Engine get() = (applicationContext as Daodian).coordinator

class Daodian : Application() {
    val coordinator by lazy { Engine(this) }
    override fun onCreate() {
        super.onCreate()
        val events = IntentFilter(Intent.ACTION_USER_PRESENT).apply {
            addAction(Intent.ACTION_USER_UNLOCKED)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(RecoveryReceiver(), events, RECEIVER_NOT_EXPORTED)
        else registerReceiver(RecoveryReceiver(), events)
        coordinator.submit(force = true)
    }
}
