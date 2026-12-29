package com.example.telecom

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.OutcomeReceiver
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import com.example.data.AudioRoute
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

enum class TelecomStatus {
    OFF,
    CONNECTING,
    ACTIVE,
    UNAVAILABLE,
}

object TelecomCallBridge {
    private const val ACCOUNT_ID = "monocall_speaker_override"

    private val _status = MutableStateFlow(TelecomStatus.OFF)
    val status: StateFlow<TelecomStatus> = _status.asStateFlow()

    @Volatile
    internal var activeConnection: MonoCallConnection? = null

    @Volatile
    internal var desiredRoute: AudioRoute = AudioRoute.SPEAKER

    private fun accountHandle(context: Context): PhoneAccountHandle {
        return PhoneAccountHandle(
            ComponentName(context, MonoCallConnectionService::class.java),
            ACCOUNT_ID,
        )
    }

    fun registerAccountIfSupported(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            _status.value = TelecomStatus.UNAVAILABLE
            return false
        }
        return try {
            val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            val handle = accountHandle(context)
            val account = PhoneAccount.builder(handle, "MonoCall")
                .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                .build()
            telecomManager.registerPhoneAccount(account)
            true
        } catch (_: Throwable) {
            _status.value = TelecomStatus.UNAVAILABLE
            false
        }
    }

    fun startSelfManagedCall(context: Context, route: AudioRoute): Boolean {
        desiredRoute = route
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            _status.value = TelecomStatus.UNAVAILABLE
            return false
        }
        if (!registerAccountIfSupported(context)) {
            return false
        }
        return try {
            val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            val handle = accountHandle(context)
            val uri = Uri.fromParts("tel", "0000", null)
            val extras = Bundle().apply {
                putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle)
                putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, route == AudioRoute.SPEAKER)
            }
            _status.value = TelecomStatus.CONNECTING
            telecomManager.placeCall(uri, extras)
            true
        } catch (_: SecurityException) {
            _status.value = TelecomStatus.UNAVAILABLE
            false
        } catch (_: Throwable) {
            _status.value = TelecomStatus.UNAVAILABLE
            false
        }
    }

    fun updateRoute(route: AudioRoute) {
        desiredRoute = route
        activeConnection?.applyRoute(route)
    }

    fun endSelfManagedCall() {
        val conn = activeConnection
        activeConnection = null
        if (conn != null) {
            try {
                conn.setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
                conn.destroy()
            } catch (_: Throwable) {
                // Ignore teardown error
            }
        }
        if (_status.value != TelecomStatus.UNAVAILABLE) {
            _status.value = TelecomStatus.OFF
        }
    }

    internal fun onConnectionActive(connection: MonoCallConnection) {
        activeConnection = connection
        _status.value = TelecomStatus.ACTIVE
        connection.applyRoute(desiredRoute)
    }

    internal fun onConnectionDestroyed() {
        activeConnection = null
        if (_status.value != TelecomStatus.UNAVAILABLE) {
            _status.value = TelecomStatus.OFF
        }
    }
}

class MonoCallConnectionService : ConnectionService() {

    override fun onCreateOutgoingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?,
    ): Connection {
        val connection = MonoCallConnection()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            connection.connectionProperties = Connection.PROPERTY_SELF_MANAGED
        }
        connection.setAudioModeIsVoip(true)
        connection.setInitializing()
        connection.setActive()
        TelecomCallBridge.onConnectionActive(connection)
        return connection
    }

    override fun onCreateOutgoingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?,
    ) {
        super.onCreateOutgoingConnectionFailed(connectionManagerPhoneAccount, request)
        TelecomCallBridge.onConnectionDestroyed()
    }
}

class MonoCallConnection : Connection() {

    private val callbackExecutor = Executors.newSingleThreadExecutor()
    @Volatile
    private var availableEndpoints: List<CallEndpoint> = emptyList()

    override fun onAvailableCallEndpointsChanged(availableEndpoints: List<CallEndpoint>) {
        super.onAvailableCallEndpointsChanged(availableEndpoints)
        this.availableEndpoints = availableEndpoints
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            applyRoute(TelecomCallBridge.desiredRoute)
        }
    }

    fun applyRoute(route: AudioRoute) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val targetType = if (route == AudioRoute.SPEAKER) {
                CallEndpoint.TYPE_SPEAKER
            } else {
                CallEndpoint.TYPE_WIRED_HEADSET
            }
            val endpoint = availableEndpoints.firstOrNull { it.endpointType == targetType }
                ?: availableEndpoints.firstOrNull {
                    route != AudioRoute.SPEAKER && it.endpointType == CallEndpoint.TYPE_EARPIECE
                }
            if (endpoint != null) {
                try {
                    requestCallEndpointChange(
                        endpoint,
                        callbackExecutor,
                        object : OutcomeReceiver<Void, android.telecom.CallEndpointException> {
                            override fun onResult(result: Void?) = Unit
                            override fun onError(error: android.telecom.CallEndpointException) = Unit
                        },
                    )
                } catch (_: Throwable) {
                    // Fallback handled by AudioRouteController
                }
            }
        } else {
            @Suppress("DEPRECATION")
            val legacyRoute = if (route == AudioRoute.SPEAKER) {
                CallAudioState.ROUTE_SPEAKER
            } else {
                CallAudioState.ROUTE_WIRED_OR_EARPIECE
            }
            try {
                @Suppress("DEPRECATION")
                setAudioRoute(legacyRoute)
            } catch (_: Throwable) {
                // Fallback handled by AudioRouteController
            }
        }
    }

    override fun onDisconnect() {
        setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
        destroy()
        TelecomCallBridge.onConnectionDestroyed()
    }

    override fun onAbort() {
        setDisconnected(DisconnectCause(DisconnectCause.CANCELED))
        destroy()
        TelecomCallBridge.onConnectionDestroyed()
    }
}
