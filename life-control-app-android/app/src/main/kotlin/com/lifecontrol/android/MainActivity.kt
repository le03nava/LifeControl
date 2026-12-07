package com.lifecontrol.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.lifecontrol.android.ui.LoginScreen

/**
 * Entry point of the POS spike. T3 of `odd/tasks/android-pos-spike.md`: the app obtains a token
 * through the public client's password grant and shows the claims the server put in it, which is
 * what T4 needs visible before anything is verified on a device.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    LoginScreen()
                }
            }
        }
    }
}
