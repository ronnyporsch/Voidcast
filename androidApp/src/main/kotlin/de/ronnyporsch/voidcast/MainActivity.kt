package de.ronnyporsch.voidcast

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import de.ronnyporsch.voidcast.platform.AppContextHolder
import de.ronnyporsch.voidcast.platform.NotificationPermission
import de.ronnyporsch.voidcast.platform.SharedText
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    // Downloads work without it, the notification showing their progress just stays hidden
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        AppContextHolder.init(this)
        askForNotificationsOnFirstDownload()
        // Not again when recreated, e.g. after the system ended the app in the background
        if (savedInstanceState == null) receiveSharedText(intent)

        setContent {
            App()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveSharedText(intent)
    }

    /** Text shared with Voidcast, e.g. a song from Shazam, which the app then searches for. */
    private fun receiveSharedText(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        // The subject, if any, would end up in the title searched for
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.getStringExtra(Intent.EXTRA_SUBJECT) ?: return
        SharedText.share(text)
    }

    /** Asks once, when the user first downloads something, so the request comes with an obvious reason. */
    private fun askForNotificationsOnFirstDownload() {
        if (!NotificationPermission.isRuntimePermission || NotificationPermission.wasAsked(this)) return
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AppSession.get().connection.downloads.requested.collect {
                    // Also asked in the meantime from the settings
                    if (NotificationPermission.wasAsked(this@MainActivity)) return@collect
                    NotificationPermission.markAsked(this@MainActivity)
                    if (!NotificationPermission.isGranted(this@MainActivity)) {
                        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }
        }
    }
}
