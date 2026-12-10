package com.example.dhepreviewer

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.dhepreviewer.ui.DheViewerScreen
import com.example.dhepreviewer.ui.theme.DheStudioTheme

class MainActivity : ComponentActivity() {
    private var incomingUri by mutableStateOf<Uri?>(null)
    private var uriVersion by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updateIncomingUri(intent)

        setContent {
            DheStudioTheme {
                DheViewerScreen(
                    initialUri = incomingUri,
                    reloadToken = uriVersion
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        updateIncomingUri(intent)
    }

    private fun updateIncomingUri(intent: Intent?) {
        val uri = intent?.data ?: intent?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        if (uri != null) {
            incomingUri = uri
            uriVersion++
        }
    }
}
