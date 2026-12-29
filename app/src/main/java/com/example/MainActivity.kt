package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
            var startCallAfterGrant by remember { mutableStateOf(false) }

            // Sync edge-to-edge system bar icon polarity with monochrome theme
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

            val permissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) { granted ->
                val permanentlyDenied = !granted && !ActivityCompat.shouldShowRequestPermissionRationale(
                    this,
                    Manifest.permission.RECORD_AUDIO,
                )
                callViewModel.updateMicPermission(
                    granted = granted,
                    permanentlyDenied = permanentlyDenied,
                )
                if (granted && startCallAfterGrant) {
                    startCallAfterGrant = false
                    callViewModel.startCall()
                } else {
                    startCallAfterGrant = false
                }
            }

            // Refresh permission state on initial display and whenever returning from Settings
            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        val granted = ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.RECORD_AUDIO,
                        ) == PackageManager.PERMISSION_GRANTED
                        callViewModel.updateMicPermission(
                            granted = granted,
                            permanentlyDenied = if (granted) {
                                false
                            } else {
                                callViewModel.uiState.value.permissionPermanentlyDenied
                            },
                        )
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            MonoCallTheme(darkTheme = uiState.isDarkTheme) {
                CallScreen(
                    uiState = uiState,
                    onSelectRetentionPolicy = callViewModel::setRetentionPolicy,
                    onSelectAudioRoute = callViewModel::setAudioRoute,
                    onCallButtonClick = {
                        if (uiState.isCallActive) {
                            callViewModel.endCall()
                        } else if (uiState.hasMicPermission) {
                            callViewModel.startCall()
                        } else if (uiState.permissionPermanentlyDenied) {
                            openAppSettings()
                        } else {
                            startCallAfterGrant = true
                            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onRequestMicPermission = {
                        startCallAfterGrant = false
                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onOpenAppSettings = ::openAppSettings,
                    onToggleArchive = callViewModel::setArchiveVisible,
                    onToggleTheme = callViewModel::toggleTheme,
                    onTogglePlayback = callViewModel::togglePlayback,
                    onDeleteRecording = callViewModel::deleteRecording,
                    onDeleteAllRecordings = callViewModel::deleteAllRecordings,
                )
            }
        }
    }

    private fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        startActivity(intent)
    }
}
