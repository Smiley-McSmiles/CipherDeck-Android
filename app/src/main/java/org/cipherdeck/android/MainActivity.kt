package org.cipherdeck.android

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.fragment.app.FragmentActivity
import org.cipherdeck.android.ui.CipherDeckRoot
import org.cipherdeck.android.ui.CipherDeckTheme
import org.cipherdeck.android.ui.VaultViewModel

class MainActivity : FragmentActivity() {
    private val vm: VaultViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        enableEdgeToEdge()
        setContent {
            CipherDeckTheme(vm.settings) {
                CipherDeckRoot(vm)
            }
        }
    }
}
