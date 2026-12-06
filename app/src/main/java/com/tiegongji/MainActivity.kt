package com.tiegongji

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import com.tiegongji.ui.TjRoot
import com.tiegongji.ui.theme.TjTheme

class MainActivity : ComponentActivity() {

    /** 从通知点进来时要求打开的页面（"review"） */
    private val screenRequest = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        screenRequest.value = intent?.getStringExtra(EXTRA_SCREEN)
        setContent {
            TjTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    TjRoot(
                        container = (application as TjApp).container,
                        initialScreen = screenRequest.value,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        screenRequest.value = intent.getStringExtra(EXTRA_SCREEN)
    }

    companion object {
        const val EXTRA_SCREEN = "extra_screen"
        const val SCREEN_REVIEW = "review"
    }
}
