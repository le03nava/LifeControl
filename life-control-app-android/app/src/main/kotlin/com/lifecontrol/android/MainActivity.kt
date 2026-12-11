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
import com.lifecontrol.android.ui.CartScreen
import com.lifecontrol.android.ui.CartState
import com.lifecontrol.android.ui.LoginScreen
import com.lifecontrol.android.ui.ScannerScreen

/**
 * Entry point of the POS app. `T3` of `odd/tasks/android-pos-spike.md` put the token in place and
 * `T5` added the screen that uses it: sign in, then scan. This phase adds the third surface — the cart —
 * and the object the first two share: [CartState] is remembered here, so a line added on the scan screen
 * is on the document the cart screen reads and charges.
 *
 * The session lives here rather than in a navigation graph because there are three screens and one
 * sale at a time; the token lives in memory on purpose (S5). Signing out and signing in both start a
 * new sale: a document opened with one operator's token is not the next operator's to charge.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var session by remember { mutableStateOf<Session?>(null) }
                    var cartOpen by remember { mutableStateOf(false) }
                    val cart = remember { CartState() }
                    when (val current = session) {
                        null -> LoginScreen(onSignedIn = { cart.reset(); session = it })
                        else -> if (cartOpen) {
                            CartScreen(
                                session = current,
                                cart = cart,
                                onKeepScanning = { cartOpen = false },
                            )
                        } else {
                            ScannerScreen(
                                session = current,
                                cart = cart,
                                onOpenCart = { cartOpen = true },
                                onSignOut = {
                                    cartOpen = false
                                    cart.reset()
                                    session = null
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
