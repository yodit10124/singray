package com.duocore.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.duocore.app.ui.DuoApp
import com.duocore.app.ui.MainViewModel
import com.duocore.app.ui.theme.DuoCoreTheme

class MainActivity : ComponentActivity() {

    private var viewModel: MainViewModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DuoCoreTheme {
                val vm: MainViewModel = viewModel()
                viewModel = vm
                DuoApp(vm)
            }
        }
        handleImportIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleImportIntent(intent)
    }

    /** sing-box://import-remote-profile?url=... 等深链直接导入 */
    private fun handleImportIntent(intent: Intent?) {
        val data = intent?.dataString ?: return
        if (data.startsWith("sing-box://") ||
            data.startsWith("singbox://") ||
            data.startsWith("singray://")
        ) {
            // ViewModel 可能还没创建，等一帧再导入
            window.decorView.post { viewModel?.importFromText(data) }
        }
    }
}
