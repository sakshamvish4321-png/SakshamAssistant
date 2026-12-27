package com.cailin.assistant.call

import android.Manifest
import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.cailin.assistant.data.DiagnosticLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Unified smart call manager coordinating:
 * 1) Official Telecom InCallService (when user explicitly sets Cailin as Default Dialer)
 * 2) Companion TelephonyCallback / PhoneStateListener + TelecomManager fallback
 *    (when user keeps their existing dialer)
 *
 * Strictly enforces during-call audio safety and never replaces the default dialer silently.
 */
class CallStateManager private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _callSnapshot = MutableStateFlow(ActiveCallSnapshot())
    val callSnapshot: StateFlow<ActiveCallSnapshot> = _callSnapshot.asStateFlow()

    private val _inCallServiceConnected = MutableStateFlow(false)
    val inCallServiceConnected: StateFlow<Boolean> = _inCallServiceConnected.asStateFlow()

    private val _isDefaultDialer = MutableStateFlow(checkIsDefaultDialer())
    val isDefaultDialer: StateFlow<Boolean> = _isDefaultDialer.asStateFlow()

    private val _duringCallModeActive = MutableStateFlow(false)
    val duringCallModeActive: StateFlow<Boolean> = _duringCallModeActive.asStateFlow()

    private var durationJob: Job? = null
    private var clearDisconnectJob: Job? = null
    private var telephonyRegistered = false
    private var activeCallRef: Call? = null
    private var inCallServiceRef: CailinInCallService? = null
    private var callCallback: Call.Callback? = null

    private var legacyPhoneListener: PhoneStateListener? = null
    private var modernTelephonyCallback: TelephonyCallback? = null

    private val callStateListeners = mutableListOf<(ActiveCallSnapshot) -> Unit>()

    init {
        refreshPermissionsAndRegisterTelephony()
    }

    fun addCallStateListener(listener: (ActiveCallSnapshot) -> Unit) {
        synchronized(callStateListeners) {
            callStateListeners.add(listener)
        }
    }

    fun checkIsDefaultDialer(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = runCatching {
                appContext.getSystemService(Context.ROLE_SERVICE) as RoleManager
            }.getOrNull()
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_DIALER)) {
                return rm.isRoleHeld(RoleManager.ROLE_DIALER)
            }
        }
        val tm = runCatching {
            appContext.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        }.getOrNull()
        return tm?.defaultDialerPackage == appContext.packageName
    }

    /**
     * Builds the official system prompt intent so the user can explicitly approve
     * or decline making Cailin the Default Dialer. Never changes silently.
     */
    fun createDefaultDialerRequestIntent(): Intent? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = runCatching {
                appContext.getSystemService(Context.ROLE_SERVICE) as RoleManager
            }.getOrNull()
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_DIALER)) {
                return rm.createRequestRoleIntent(RoleManager.ROLE_DIALER)
            }
        }
        return Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).apply {
            putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, appContext.packageName)
        }
    }

    fun refreshDefaultDialerStatus() {
        _isDefaultDialer.value = checkIsDefaultDialer()
    }

    fun hasPhoneStatePermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED

    fun hasCallPhonePermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED

    fun hasAnswerCallsPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.ANSWER_PHONE_CALLS) ==
            PackageManager.PERMISSION_GRANTED

    fun getControlMode(): CallControlMode = when {
        _inCallServiceConnected.value || _isDefaultDialer.value -> CallControlMode.DEFAULT_DIALER_INCALL
        hasPhoneStatePermission() || hasAnswerCallsPermission() || hasCallPhonePermission() ->
            CallControlMode.COMPANION_TELEPHONY
        else -> CallControlMode.PERMISSION_REQUIRED
    }

    fun isCallActiveOrRinging(): Boolean = _callSnapshot.value.phase.isOngoingOrRinging()

    fun refreshPermissionsAndRegisterTelephony() {
        refreshDefaultDialerStatus()
        if (!telephonyRegistered && hasPhoneStatePermission()) {
            registerTelephonyObserver()
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun registerTelephonyObserver() {
        val tm = runCatching {
            appContext.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        }.getOrNull() ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                override fun onCallStateChanged(state: Int) {
                    handleCompanionTelephonyState(state, "")
                }
            }
            val registered = runCatching {
                tm.registerTelephonyCallback(appContext.mainExecutor, cb)
                modernTelephonyCallback = cb
                true
            }.getOrDefault(false)
            telephonyRegistered = registered
        } else {
            val listener = object : PhoneStateListener() {
                @Deprecated("Deprecated in Java")
                override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                    handleCompanionTelephonyState(state, phoneNumber.orEmpty())
                }
            }
            runCatching {
                tm.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
                legacyPhoneListener = listener
                telephonyRegistered = true
            }
        }
        if (telephonyRegistered) {
            DiagnosticLogger.log("Call", "Telephony call-state listener registered")
        }
    }

    private fun handleCompanionTelephonyState(state: Int, incomingNumber: String) {
        // When InCallService holds an active Telecom Call, Telecom events are authoritative.
        if (_inCallServiceConnected.value && activeCallRef != null) return

        val prev = _callSnapshot.value
        val now = System.currentTimeMillis()
        when (state) {
            TelephonyManager.CALL_STATE_RINGING -> {
                clearDisconnectJob?.cancel()
                val num = incomingNumber.ifBlank { prev.phoneNumber }
                val name = ContactsHelper.lookupCallerName(appContext, num)
                updateSnapshot(
                    ActiveCallSnapshot(
                        callId = "telephony_${now}",
                        displayName = name,
                        phoneNumber = num,
                        phase = CallPhase.INCOMING,
                        startedAtMs = now,
                        isMuted = readAudioManagerMute(),
                        audioRoute = readAudioManagerRoute(),
                        supportsHold = false,
                        controlledByInCallService = false
                    )
                )
                DiagnosticLogger.log("Call", "Companion state: RINGING")
            }

            TelephonyManager.CALL_STATE_OFFHOOK -> {
                clearDisconnectJob?.cancel()
                val connectedMs = if (prev.connectedAtMs > 0L) prev.connectedAtMs else now
                val startedMs = if (prev.startedAtMs > 0L) prev.startedAtMs else now
                updateSnapshot(
                    prev.copy(
                        callId = prev.callId.ifEmpty { "telephony_${now}" },
                        phase = CallPhase.ACTIVE,
                        startedAtMs = startedMs,
                        connectedAtMs = connectedMs,
                        isMuted = readAudioManagerMute(),
                        audioRoute = readAudioManagerRoute(),
                        controlledByInCallService = false
                    )
                )
                startDurationTicker()
                DiagnosticLogger.log("Call", "Companion state: ACTIVE/OFFHOOK")
            }

            TelephonyManager.CALL_STATE_IDLE -> {
                if (prev.phase != CallPhase.IDLE && prev.phase != CallPhase.DISCONNECTED) {
                    markDisconnected("Call ended")
                }
            }
        }
    }

    internal fun onInCallServiceBound(service: CailinInCallService) {
        inCallServiceRef = service
        _inCallServiceConnected.value = true
        refreshDefaultDialerStatus()
        DiagnosticLogger.log("Call", "InCallService connected")
    }

    internal fun onInCallServiceUnbound(service: CailinInCallService) {
        if (inCallServiceRef === service) {
            inCallServiceRef = null
            _inCallServiceConnected.value = false
            activeCallRef = null
            DiagnosticLogger.log("Call", "InCallService unbound")
        }
    }

    internal fun onTelecomCallAdded(call: Call) {
        clearDisconnectJob?.cancel()
        activeCallRef?.let { prev ->
            callCallback?.let { runCatching { prev.unregisterCallback(it) } }
        }
        activeCallRef = call
        val cb = object : Call.Callback() {
            override fun onStateChanged(call: Call, state: Int) {
                syncFromTelecomCall(call)
            }

            override fun onDetailsChanged(call: Call, details: Call.Details) {
                syncFromTelecomCall(call)
            }
        }
        callCallback = cb
        call.registerCallback(cb)
        syncFromTelecomCall(call)
        DiagnosticLogger.log("Call", "Telecom call added (${mapTelecomState(resolveTelecomState(call)).label})")
    }

    internal fun onTelecomCallRemoved(call: Call) {
        callCallback?.let { runCatching { call.unregisterCallback(it) } }
        if (activeCallRef === call) {
            activeCallRef = null
            callCallback = null
            val cause = runCatching { call.details?.disconnectCause?.label?.toString() }.getOrNull().orEmpty()
            markDisconnected(cause.ifBlank { "Call ended" })
            DiagnosticLogger.log("Call", "Telecom call removed")
        }
    }

    internal fun onInCallAudioStateChanged(audioState: CallAudioState?) {
        if (audioState == null) return
        val current = _callSnapshot.value
        val route = mapRoute(audioState.route)
        val avail = buildSet {
            val mask = audioState.supportedRouteMask
            if ((mask and CallAudioState.ROUTE_EARPIECE) != 0) add(CallAudioRoute.EARPIECE)
            if ((mask and CallAudioState.ROUTE_SPEAKER) != 0) add(CallAudioRoute.SPEAKER)
            if ((mask and CallAudioState.ROUTE_BLUETOOTH) != 0) add(CallAudioRoute.BLUETOOTH)
            if ((mask and CallAudioState.ROUTE_WIRED_HEADSET) != 0) add(CallAudioRoute.WIRED_HEADSET)
        }.ifEmpty { setOf(CallAudioRoute.EARPIECE, CallAudioRoute.SPEAKER) }

        updateSnapshot(
            current.copy(
                isMuted = audioState.isMuted,
                audioRoute = route,
                availableRoutes = avail
            )
        )
    }

    private fun syncFromTelecomCall(call: Call) {
        val details = call.details
        val stateInt = resolveTelecomState(call)
        val phase = mapTelecomState(stateInt)

        val number = details?.handle?.schemeSpecificPart.orEmpty().trim()
        val telecomContactName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            details?.contactDisplayName.orEmpty().trim()
        } else {
            ""
        }
        val callerDisplayName = details?.callerDisplayName.orEmpty().trim()
        val resolvedName = telecomContactName
            .ifBlank { callerDisplayName }
            .ifBlank { ContactsHelper.lookupCallerName(appContext, number) }

        val caps = details?.callCapabilities ?: 0
        val supportsHold = (caps and Call.Details.CAPABILITY_HOLD) != 0 ||
            (caps and Call.Details.CAPABILITY_SUPPORT_HOLD) != 0

        val now = System.currentTimeMillis()
        val prev = _callSnapshot.value
        val startedMs = if (prev.startedAtMs > 0L) prev.startedAtMs else now
        val connectedMs = when {
            phase == CallPhase.ACTIVE || phase == CallPhase.ON_HOLD -> {
                val telecomConnect = details?.connectTimeMillis ?: 0L
                when {
                    telecomConnect > 0L -> telecomConnect
                    prev.connectedAtMs > 0L -> prev.connectedAtMs
                    else -> now
                }
            }
            else -> prev.connectedAtMs
        }

        val audioState = inCallServiceRef?.callAudioState
        val muted = audioState?.isMuted ?: prev.isMuted
        val route = if (audioState != null) mapRoute(audioState.route) else prev.audioRoute

        updateSnapshot(
            ActiveCallSnapshot(
                callId = details?.id ?: prev.callId.ifEmpty { "call_$now" },
                displayName = resolvedName,
                phoneNumber = number,
                phase = phase,
                startedAtMs = startedMs,
                connectedAtMs = connectedMs,
                durationSec = if (connectedMs > 0L && (phase == CallPhase.ACTIVE || phase == CallPhase.ON_HOLD)) {
                    ((now - connectedMs) / 1000L).coerceAtLeast(0L)
                } else {
                    prev.durationSec
                },
                isMuted = muted,
                audioRoute = route,
                availableRoutes = prev.availableRoutes,
                supportsHold = supportsHold,
                controlledByInCallService = true,
                disconnectReason = if (phase == CallPhase.DISCONNECTED) {
                    details?.disconnectCause?.label?.toString().orEmpty()
                } else {
                    ""
                }
            )
        )

        if (phase == CallPhase.ACTIVE || phase == CallPhase.ON_HOLD) {
            startDurationTicker()
        } else if (phase == CallPhase.DISCONNECTED) {
            markDisconnected(details?.disconnectCause?.label?.toString().orEmpty().ifBlank { "Call ended" })
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveTelecomState(call: Call): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            call.details?.state ?: call.state
        } else {
            call.state
        }
    }

    private fun mapTelecomState(state: Int): CallPhase = when (state) {
        Call.STATE_RINGING -> CallPhase.INCOMING
        Call.STATE_DIALING, Call.STATE_CONNECTING -> CallPhase.DIALING
        Call.STATE_ACTIVE -> CallPhase.ACTIVE
        Call.STATE_HOLDING -> CallPhase.ON_HOLD
        Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED -> CallPhase.DISCONNECTED
        else -> CallPhase.IDLE
    }

    private fun mapRoute(route: Int): CallAudioRoute = when (route) {
        CallAudioState.ROUTE_SPEAKER -> CallAudioRoute.SPEAKER
        CallAudioState.ROUTE_BLUETOOTH -> CallAudioRoute.BLUETOOTH
        CallAudioState.ROUTE_WIRED_HEADSET -> CallAudioRoute.WIRED_HEADSET
        else -> CallAudioRoute.EARPIECE
    }

    // --- Public Call Control APIs ---

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun answerIncomingCall(): CallActionResult {
        val call = activeCallRef
        if (call != null && _inCallServiceConnected.value) {
            return runCatching {
                call.answer(VideoProfile.STATE_AUDIO_ONLY)
                DiagnosticLogger.log("Call", "Answered via InCallService")
                CallActionResult(true, "Call answered")
            }.getOrElse {
                CallActionResult(false, "Could not answer call: ${it.message}", errorCode = "answer_failed")
            }
        }

        if (!hasAnswerCallsPermission()) {
            return CallActionResult(
                ok = false,
                message = "Allow Answer Phone Calls permission or set Cailin as default dialer.",
                errorCode = "missing_answer_permission",
                requiresPermission = Manifest.permission.ANSWER_PHONE_CALLS
            )
        }
        val tm = appContext.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            ?: return CallActionResult(false, "TelecomManager unavailable", errorCode = "no_telecom")

        return runCatching {
            tm.acceptRingingCall()
            DiagnosticLogger.log("Call", "Answered via TelecomManager")
            CallActionResult(true, "Call answered")
        }.getOrElse {
            CallActionResult(false, "Could not answer incoming call: ${it.message}", errorCode = "answer_failed")
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun rejectIncomingCall(): CallActionResult {
        val call = activeCallRef
        if (call != null && _inCallServiceConnected.value) {
            return runCatching {
                call.reject(false, null)
                DiagnosticLogger.log("Call", "Rejected via InCallService")
                CallActionResult(true, "Call rejected")
            }.getOrElse {
                CallActionResult(false, "Could not reject call: ${it.message}", errorCode = "reject_failed")
            }
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return CallActionResult(
                ok = false,
                message = "Rejecting calls without Default Dialer requires Android 9+.",
                errorCode = "requires_default_dialer",
                requiresDefaultDialer = true
            )
        }
        if (!hasAnswerCallsPermission()) {
            return CallActionResult(
                ok = false,
                message = "Allow Answer Phone Calls permission to reject calls.",
                errorCode = "missing_answer_permission",
                requiresPermission = Manifest.permission.ANSWER_PHONE_CALLS
            )
        }
        val tm = appContext.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            ?: return CallActionResult(false, "TelecomManager unavailable", errorCode = "no_telecom")
        val ok = runCatching { tm.endCall() }.getOrDefault(false)
        return if (ok) {
            DiagnosticLogger.log("Call", "Rejected via TelecomManager.endCall")
            CallActionResult(true, "Call rejected")
        } else {
            CallActionResult(
                ok = false,
                message = "Device denied call rejection in companion mode. Default Dialer mode gives full control.",
                errorCode = "reject_failed",
                requiresDefaultDialer = !_isDefaultDialer.value
            )
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun endActiveCall(): CallActionResult {
        val call = activeCallRef
        if (call != null && _inCallServiceConnected.value) {
            return runCatching {
                call.disconnect()
                DiagnosticLogger.log("Call", "Ended via InCallService")
                CallActionResult(true, "Call ended")
            }.getOrElse {
                CallActionResult(false, "Could not end call: ${it.message}", errorCode = "end_failed")
            }
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return CallActionResult(
                ok = false,
                message = "Ending calls requires Android 9+ or Default Dialer mode.",
                errorCode = "requires_default_dialer",
                requiresDefaultDialer = true
            )
        }
        if (!hasAnswerCallsPermission()) {
            return CallActionResult(
                ok = false,
                message = "Allow Answer Phone Calls permission to end calls.",
                errorCode = "missing_answer_permission",
                requiresPermission = Manifest.permission.ANSWER_PHONE_CALLS
            )
        }
        val tm = appContext.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            ?: return CallActionResult(false, "TelecomManager unavailable", errorCode = "no_telecom")
        val ok = runCatching { tm.endCall() }.getOrDefault(false)
        return if (ok) {
            DiagnosticLogger.log("Call", "Ended via TelecomManager.endCall")
            CallActionResult(true, "Call ended")
        } else {
            CallActionResult(
                ok = false,
                message = "Could not end active call in companion mode.",
                errorCode = "end_failed",
                requiresDefaultDialer = !_isDefaultDialer.value
            )
        }
    }

    fun holdCall(): CallActionResult {
        val call = activeCallRef
        if (call == null || !_inCallServiceConnected.value) {
            return CallActionResult(
                ok = false,
                message = "Holding calls requires Cailin to be approved as Default Dialer.",
                errorCode = "requires_default_dialer",
                requiresDefaultDialer = true
            )
        }
        if (!_callSnapshot.value.supportsHold) {
            return CallActionResult(false, "Hold is not supported for this call by the carrier/state.", errorCode = "unsupported")
        }
        return runCatching {
            call.hold()
            CallActionResult(true, "Call placed on hold")
        }.getOrElse {
            CallActionResult(false, "Failed to hold call: ${it.message}", errorCode = "hold_failed")
        }
    }

    fun resumeCall(): CallActionResult {
        val call = activeCallRef
        if (call == null || !_inCallServiceConnected.value) {
            return CallActionResult(
                ok = false,
                message = "Resuming held calls requires Cailin to be approved as Default Dialer.",
                errorCode = "requires_default_dialer",
                requiresDefaultDialer = true
            )
        }
        return runCatching {
            call.unhold()
            CallActionResult(true, "Call resumed")
        }.getOrElse {
            CallActionResult(false, "Failed to resume call: ${it.message}", errorCode = "resume_failed")
        }
    }

    @Suppress("DEPRECATION")
    fun setSpeakerphone(enabled: Boolean): CallActionResult {
        val service = inCallServiceRef
        if (service != null && _inCallServiceConnected.value) {
            val route = if (enabled) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_WIRED_OR_EARPIECE
            return runCatching {
                service.setAudioRoute(route)
                updateSnapshot(
                    _callSnapshot.value.copy(
                        audioRoute = if (enabled) CallAudioRoute.SPEAKER else CallAudioRoute.EARPIECE
                    )
                )
                CallActionResult(true, if (enabled) "Speakerphone on" else "Speakerphone off")
            }.getOrElse {
                CallActionResult(false, "Could not switch speaker route: ${it.message}", errorCode = "speaker_failed")
            }
        }

        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (enabled) {
                    val speaker = am.availableCommunicationDevices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    }
                    if (speaker != null) am.setCommunicationDevice(speaker) else false
                } else {
                    am.clearCommunicationDevice()
                    true
                }
            } else {
                am.isSpeakerphoneOn = enabled
                true
            }
        }.getOrDefault(false)

        return if (ok) {
            updateSnapshot(
                _callSnapshot.value.copy(
                    audioRoute = if (enabled) CallAudioRoute.SPEAKER else CallAudioRoute.EARPIECE
                )
            )
            CallActionResult(true, if (enabled) "Speakerphone on" else "Speakerphone off")
        } else {
            CallActionResult(
                ok = false,
                message = "Speaker control blocked outside Default Dialer on this Android version.",
                errorCode = "speaker_failed",
                requiresDefaultDialer = !_isDefaultDialer.value
            )
        }
    }

    fun setMicrophoneMuted(muted: Boolean): CallActionResult {
        val service = inCallServiceRef
        if (service != null && _inCallServiceConnected.value) {
            return runCatching {
                service.setMuted(muted)
                updateSnapshot(_callSnapshot.value.copy(isMuted = muted))
                CallActionResult(true, if (muted) "Microphone muted" else "Microphone unmuted")
            }.getOrElse {
                CallActionResult(false, "Could not change mute state: ${it.message}", errorCode = "mute_failed")
            }
        }

        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return runCatching {
            am.isMicrophoneMute = muted
            updateSnapshot(_callSnapshot.value.copy(isMuted = muted))
            CallActionResult(true, if (muted) "Microphone muted" else "Microphone unmuted")
        }.getOrElse {
            CallActionResult(
                ok = false,
                message = "Microphone mute requires Default Dialer or MODIFY_AUDIO_SETTINGS.",
                errorCode = "mute_failed"
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun placeOutgoingCall(numberOrQuery: String, displayName: String = ""): CallActionResult {
        if (!hasCallPhonePermission()) {
            return CallActionResult(
                ok = false,
                message = "Allow Phone Calls permission to initiate calls.",
                errorCode = "missing_call_permission",
                requiresPermission = Manifest.permission.CALL_PHONE
            )
        }
        val uri = Uri.fromParts("tel", numberOrQuery.trim(), null)
        val tm = appContext.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
        val placedViaTelecom = if (tm != null && _isDefaultDialer.value) {
            runCatching {
                tm.placeCall(uri, null)
                true
            }.getOrDefault(false)
        } else {
            false
        }
        if (placedViaTelecom) {
            DiagnosticLogger.log("Call", "Placed outgoing call via TelecomManager")
            return CallActionResult(true, "Calling ${displayName.ifBlank { numberOrQuery }}")
        }

        val intent = Intent(Intent.ACTION_CALL, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            appContext.startActivity(intent)
            DiagnosticLogger.log("Call", "Placed outgoing call via ACTION_CALL")
            CallActionResult(true, "Calling ${displayName.ifBlank { numberOrQuery }}")
        }.getOrElse {
            CallActionResult(false, "Could not place call: ${it.message}", errorCode = "call_failed")
        }
    }

    fun setDuringCallModeActive(active: Boolean) {
        _duringCallModeActive.value = active
    }

    private fun markDisconnected(reason: String) {
        durationJob?.cancel()
        durationJob = null
        val prev = _callSnapshot.value
        val finalDuration = if (prev.connectedAtMs > 0L) {
            ((System.currentTimeMillis() - prev.connectedAtMs) / 1000L).coerceAtLeast(prev.durationSec)
        } else {
            prev.durationSec
        }
        updateSnapshot(
            prev.copy(
                phase = CallPhase.DISCONNECTED,
                durationSec = finalDuration,
                disconnectReason = reason
            )
        )
        clearDisconnectJob?.cancel()
        clearDisconnectJob = scope.launch {
            delay(3_200L)
            if (_callSnapshot.value.phase == CallPhase.DISCONNECTED) {
                _duringCallModeActive.value = false
                updateSnapshot(ActiveCallSnapshot())
            }
        }
    }

    private fun startDurationTicker() {
        if (durationJob?.isActive == true) return
        durationJob = scope.launch {
            while (isActive) {
                val cur = _callSnapshot.value
                if (cur.phase == CallPhase.ACTIVE || cur.phase == CallPhase.ON_HOLD) {
                    val base = if (cur.connectedAtMs > 0L) cur.connectedAtMs else cur.startedAtMs
                    val elapsed = if (base > 0L) ((System.currentTimeMillis() - base) / 1000L).coerceAtLeast(0L) else 0L
                    if (elapsed != cur.durationSec) {
                        _callSnapshot.value = cur.copy(durationSec = elapsed)
                    }
                } else {
                    break
                }
                delay(1_000L)
            }
        }
    }

    private fun updateSnapshot(next: ActiveCallSnapshot) {
        _callSnapshot.value = next
        if (next.phase.isOngoingOrRinging()) {
            _duringCallModeActive.value = true
        }
        val listeners = synchronized(callStateListeners) { callStateListeners.toList() }
        listeners.forEach { runCatching { it(next) } }
    }

    @Suppress("DEPRECATION")
    private fun readAudioManagerMute(): Boolean {
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return runCatching { am.isMicrophoneMute }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    private fun readAudioManagerRoute(): CallAudioRoute {
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return if (runCatching { am.isSpeakerphoneOn }.getOrDefault(false)) {
            CallAudioRoute.SPEAKER
        } else {
            CallAudioRoute.EARPIECE
        }
    }

    companion object {
        @Volatile
        private var instance: CallStateManager? = null

        fun get(context: Context): CallStateManager =
            instance ?: synchronized(this) {
                instance ?: CallStateManager(context.applicationContext).also { instance = it }
            }
    }
}
