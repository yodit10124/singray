package com.duocore.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.duocore.app.ui.DuoApp
import com.duocore.app.ui.MainViewModel
import com.duocore.app.ui.theme.DuoCoreTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DuoCoreTheme {
                val viewModel: MainViewModel = viewModel()
                DuoApp(viewModel)
            }
        }
    }
}
