package io.github.jhonfu.daodian

import android.app.Application
import android.content.Intent
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import io.github.jhonfu.daodian.data.AppItem
import io.github.jhonfu.daodian.data.Apps
import io.github.jhonfu.daodian.domain.CardMode
import io.github.jhonfu.daodian.ui.DaodianApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val model by viewModels<HomeModel>()
    private var cardUnconfirmed by mutableStateOf(false)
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
        lifecycleScope.launch {
            // Recheck the root intent after a launcher/notification re-entry or recreation.
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.engine.state.filterNotNull().map { it.hideFromRecents }.distinctUntilChanged().collect {
                    cardUnconfirmed = !applyRecentsVisibility(it)
                }
            }
        }
        setContent { DaodianApp(model, cardUnconfirmed, ::closeInterface) }
    }

    private fun closeInterface(mode: CardMode) {
        if (isFinishing || isDestroyed) return
        when (mode) {
            CardMode.REMOVE -> if (isTaskRoot) finishAndRemoveTask() else finish()
            CardMode.KEEP -> if (!isTaskRoot || !runCatching { moveTaskToBack(false) }.getOrDefault(false)) {
                suggestHome()
            }
            CardMode.HIDE -> {
                // A user-initiated HOME makes the launcher the current task. Moving back alone
                // can uncover an arbitrary app and leave a preview in the task switcher.
                cardUnconfirmed = !applyRecentsVisibility(true)
                val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { startActivity(home) }.onFailure { suggestHome() }
            }
        }
    }

    private fun suggestHome() = Toast.makeText(this, "请按系统主页键返回桌面", Toast.LENGTH_LONG).show()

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
