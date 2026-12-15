package io.github.jhonfu.daodian

import android.app.Application
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.jhonfu.daodian.data.AppItem
import io.github.jhonfu.daodian.data.Apps
import io.github.jhonfu.daodian.ui.DaodianApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val model by viewModels<HomeModel>()
    // A setting can change without any service callback if the system fails to bind.
    private val accessibilityChanges = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { model.engine.submit() }
    }

    override fun onStart() {
        super.onStart()
        runCatching {
            contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, accessibilityChanges,
            )
        }
    }

    override fun onStop() {
        runCatching { contentResolver.unregisterContentObserver(accessibilityChanges) }
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { DaodianApp(model, ::closeInterface) }
    }

    private fun closeInterface() {
        if (isFinishing || isDestroyed) return
        // A non-root activity may belong to a task that was started by another app.
        if (isTaskRoot) finishAndRemoveTask() else finish()
    }
    override fun onResume() {
        super.onResume()
        model.refresh()
    }
}

class HomeModel(application: Application) : AndroidViewModel(application) {
    val engine = application.engine
    private val catalog = Apps(application)
    val apps = MutableStateFlow<List<AppItem>?>(null)
    fun reconnect() = engine.submit(force = true, retryMonitor = true, retryListener = true)
    fun refresh() {
        engine.submit(force = true, retryMonitor = true)
        viewModelScope.launch {
            apps.value = withContext(Dispatchers.IO) { runCatching { catalog.list() }.getOrDefault(emptyList()) }
        }
    }
}
