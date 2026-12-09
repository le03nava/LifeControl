package com.lifecontrol.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.lifecontrol.android.data.Session
import com.lifecontrol.android.ui.LoginScreen
import com.lifecontrol.android.ui.ScannerScreen

/**
 * Entry point of the POS app. `T3` of `odd/tasks/android-pos-spike.md` put the token in place and
 * `T5` added the screen that uses it: sign in, then scan. The session lives here rather than in a
 * navigation graph because there are two screens, and the token lives in memory on purpose (S5).
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var session by remember { mutableStateOf<Session?>(null) }
                    when (val current = session) {
                        null -> LoginScreen(onSignedIn = { session = it })
                        else -> ScannerScreen(session = current, onSignOut = { session = null })
                    }
                }
            }
        }
    }
}
