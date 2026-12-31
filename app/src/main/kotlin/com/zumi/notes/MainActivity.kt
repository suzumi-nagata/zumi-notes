package com.zumi.notes

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableIntStateOf
import androidx.core.view.WindowCompat
import com.zumi.notes.ui.LibraryScreen
import com.zumi.notes.ui.ZumiTheme
import com.zumi.notes.vault.VaultStore

class MainActivity : ComponentActivity() {
    private val store by lazy { VaultStore(applicationContext) }
    private val refreshTick = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        setContent {
            ZumiTheme {
                LibraryScreen(
                    store = store,
                    refreshTick = refreshTick.intValue,
                    onOpenNote = { uri, name ->
                        startActivity(EditorActivity.intent(this, uri, name))
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshTick.intValue++
    }
}

