package io.github.jhonfu.daodian

import android.app.Application
import android.os.Bundle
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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { DaodianApp(model) }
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
    fun refresh() {
        engine.submit(force = true, retryMonitor = true)
        viewModelScope.launch {
            apps.value = withContext(Dispatchers.IO) { runCatching { catalog.list() }.getOrDefault(emptyList()) }
        }
    }
}
