package com.nitomash.bpmplayer

import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.nitomash.bpmplayer.R
import com.nitomash.bpmplayer.data.linkimport.ImportActions
import com.nitomash.bpmplayer.data.bpm.MassBpmNotifier
import com.nitomash.bpmplayer.data.bpm.MassBpmCoordinator
import com.nitomash.bpmplayer.ui.editor.MassBpmNavigation
import com.nitomash.bpmplayer.data.player.PlaybackSession
import com.nitomash.bpmplayer.data.sharing.LinkHandling
import com.nitomash.bpmplayer.domain.sharing.CollectionShareLink
import com.nitomash.bpmplayer.ui.BpmPlayerApp
import com.nitomash.bpmplayer.ui.importlink.ImportNavigation
import com.nitomash.bpmplayer.ui.theme.BpmPlayerTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private var showLinkHandlingHint by mutableStateOf(false)
    private var startupHintDismissedState by mutableStateOf(false)
    private var importHintDismissedState by mutableStateOf(false)
    private var openPlayerRequested by mutableStateOf(false)

    private var startupHintDismissed: Boolean
        get() = startupHintDismissedState
        set(value) {
            startupHintDismissedState = value
            getSharedPreferences(LINK_HANDLING_PREFS, MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_STARTUP_HINT_DISMISSED, value)
                .apply()
        }

    private var importHintDismissed: Boolean
        get() = importHintDismissedState
        set(value) {
            importHintDismissedState = value
            getSharedPreferences(LINK_HANDLING_PREFS, MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_IMPORT_HINT_DISMISSED, value)
                .apply()
        }

    @Inject
    lateinit var playbackSession: PlaybackSession

    @Inject
    lateinit var importNavigation: ImportNavigation

    @Inject
    lateinit var massBpmNavigation: MassBpmNavigation

    @Inject
    lateinit var massBpmCoordinator: MassBpmCoordinator

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            try {
                massBpmCoordinator.recover()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
        applyEdgeToEdge()
        handleIntent(intent)
        showLinkHandlingHint = !LinkHandling.isAllowed(this)
        val prefs = getSharedPreferences(LINK_HANDLING_PREFS, MODE_PRIVATE)
        startupHintDismissedState = prefs.getBoolean(KEY_STARTUP_HINT_DISMISSED, false)
        importHintDismissedState = prefs.getBoolean(KEY_IMPORT_HINT_DISMISSED, false)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onPause(owner: LifecycleOwner) {
                playbackSession.stopPreviewOnFocusLoss()
            }

            override fun onStop(owner: LifecycleOwner) {
                playbackSession.stopPreviewOnFocusLoss()
                playbackSession.saveResumeState()
            }
        })
        setContent {
            BpmPlayerTheme {
                BpmPlayerApp(
                    importNavigation = importNavigation,
                    massBpmNavigation = massBpmNavigation,
                    showLinkHandlingHint = showLinkHandlingHint,
                    startupHintDismissed = startupHintDismissed,
                    importHintDismissed = importHintDismissed,
                    openPlayerRequested = openPlayerRequested,
                    onPlayerOpened = { openPlayerRequested = false },
                    onOpenLinkHandlingSettings = ::openLinkHandlingSettings,
                    onDismissStartupHint = { startupHintDismissed = true },
                    onDismissImportHint = { importHintDismissed = true },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        showLinkHandlingHint = !LinkHandling.isAllowed(this)
    }

    @Suppress("DEPRECATION")
    private fun applyEdgeToEdge() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS or
                    WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION,
            )
        }
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.R until Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
        }
        val darkTheme = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(window, window.decorView).run {
            isAppearanceLightStatusBars = !darkTheme
            isAppearanceLightNavigationBars = !darkTheme
        }
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            ACTION_OPEN_PLAYER -> {
                openPlayerRequested = true
                intent.action = null
            }
            MassBpmNotifier.ACTION_OPEN -> {
                intent.getStringExtra(MassBpmNotifier.EXTRA_SESSION)?.let(massBpmNavigation::open)
                intent.action = null
            }
            ImportActions.OPEN_IMPORT -> {
                importNavigation.openImport(intent.getStringExtra(ImportActions.EXTRA_JOB_ID))
            }

            Intent.ACTION_VIEW -> {
                val data = intent.dataString ?: return
                val links = runCatching { CollectionShareLink.parse(data) }
                    .onFailure { showInvalidLink() }
                    .getOrNull() ?: return
                importNavigation.openImport(null, links)
            }
        }
    }

    private fun showInvalidLink() {
        Toast.makeText(this, R.string.import_error_unsupported, Toast.LENGTH_LONG).show()
    }

    private fun openLinkHandlingSettings() {
        startActivity(LinkHandling.settingsIntent(this))
    }

    companion object {
        const val ACTION_OPEN_PLAYER = "com.nitomash.bpmplayer.action.OPEN_PLAYER"
        private const val LINK_HANDLING_PREFS = "link_handling"
        private const val KEY_STARTUP_HINT_DISMISSED = "startup_hint_dismissed"
        private const val KEY_IMPORT_HINT_DISMISSED = "import_hint_dismissed"
    }
}
