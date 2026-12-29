package com.example

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.tile.MonoCallTileService
import com.example.ui.CallScreen
import com.example.ui.theme.MonoCallTheme
import com.example.viewmodel.CallViewModel

class MainActivity : ComponentActivity() {

    private val callViewModel: CallViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(Color.BLACK),
        )

        setContent {
            val uiState by callViewModel.uiState.collectAsStateWithLifecycle()
            val lifecycleOwner = LocalLifecycleOwner.current

            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        callViewModel.refreshAutoKeyboardState()
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                }
            }

            LaunchedEffect(uiState.isDarkTheme) {
                val barStyle = if (uiState.isDarkTheme) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle,
                )
            }

            // Optional notification permission on Android 13+ so the ongoing timer shows in shade.
            // Call starts regardless of whether notification permission is granted.
            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) { _ ->
                callViewModel.startCall()
            }

            MonoCallTheme(darkTheme = uiState.isDarkTheme) {
                CallScreen(
                    uiState = uiState,
                    onSelectAudioMode = callViewModel::setAudioMode,
                    onSelectAudioRoute = callViewModel::setAudioRoute,
                    onCallButtonClick = {
                        if (uiState.isCallActive) {
                            callViewModel.endCall()
                        } else if (
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(
                                this@MainActivity,
                                Manifest.permission.POST_NOTIFICATIONS,
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            callViewModel.startCall()
                        }
                    },
                    onToggleTheme = callViewModel::toggleTheme,
                    onAddQuickTile = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        { requestAddQuickSettingsTile() }
                    } else {
                        null
                    },
                    onOpenAccessibilitySettings = ::openAccessibilitySettings,
                    onToggleAutoDetection = callViewModel::toggleAutoDetection,
                    onSelectTriggerMode = callViewModel::setTriggerMode,
                    onSelectAutoStopDelay = callViewModel::setAutoStopDelay,
                )
            }
        }
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: RuntimeException) {
            // Ignore if system settings activity is unavailable
        }
    }

    private fun requestAddQuickSettingsTile() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        try {
            val statusBarManager = getSystemService(StatusBarManager::class.java) ?: return
            statusBarManager.requestAddTileService(
                ComponentName(this, MonoCallTileService::class.java),
                getString(R.string.tile_label),
                Icon.createWithResource(this, R.drawable.ic_stat_monocall),
                mainExecutor,
            ) { _ -> }
        } catch (_: RuntimeException) {
            // Ignore if system refuses prompt
        }
    }
}
