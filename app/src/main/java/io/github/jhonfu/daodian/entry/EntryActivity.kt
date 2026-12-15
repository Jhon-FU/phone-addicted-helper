package io.github.jhonfu.daodian.entry

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import io.github.jhonfu.daodian.MainActivity
import io.github.jhonfu.daodian.data.Apps
import io.github.jhonfu.daodian.data.planStore
import io.github.jhonfu.daodian.domain.EntryDecision
import io.github.jhonfu.daodian.domain.decideEntry
import io.github.jhonfu.daodian.engine
import io.github.jhonfu.daodian.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** One explicit tap, one decision. Never launch later if the user left during a cold read. */
class EntryActivity : ComponentActivity() {
    private var result by mutableStateOf<EntryDecision?>(null)
    private var work: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { Theme { EntryMessage(result, ::finish) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        } } }
    }

    override fun onResume() {
        super.onResume()
        if (result != null) return
        val target = intent.getStringExtra(TARGET).orEmpty()
        work = lifecycleScope.launch {
            try {
                val launch = withContext(Dispatchers.IO) {
                    if (target.isBlank() || !Apps(applicationContext).safe(target)) null
                    else packageManager.getLaunchIntentForPackage(target)?.takeIf { it.component?.packageName == target }
                }
                val state = planStore.data.first()
                ensureActive()
                if (isFinishing || isDestroyed) return@launch
                val decision = if (launch == null) EntryDecision.Unavailable else decideEntry(state, target, engine.now())
                if (decision == EntryDecision.Open && launch != null) {
                    startActivity(launch)
                    finish()
                } else result = decision
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                result = EntryDecision.Unavailable
            }
        }
    }

    override fun onPause() {
        work?.cancel()
        super.onPause()
    }
}

@Composable
private fun EntryMessage(result: EntryDecision?, done: () -> Unit, manage: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.Center) {
            if (result == null) {
                CircularProgressIndicator()
            } else Column(Modifier.widthIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                IconBox(Glyph.MOON)
                if (result is EntryDecision.Rest) {
                    Text(if (result.testing) "白天测试中" else "到点了，晚安", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    val pattern = if (result.testing) "HH:mm:ss" else "HH:mm"
                    Hint("${stamp(result.until, pattern)} 恢复使用。届时请重新点开。")
                } else {
                    Text("此入口暂不可用", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Hint("请确认应用仍在限制名单中、可以正常启动，并检查本机计划。")
                }
                Primary("知道了", click = done)
                TextButton(onClick = manage) { Text("打开到点") }
            }
        }
    }
}
