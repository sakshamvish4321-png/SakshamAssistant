package com.cailin.assistant.callscreening

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import com.cailin.assistant.call.ContactsHelper
import com.cailin.assistant.data.DiagnosticLogger
import com.cailin.assistant.service.CailinController

/**
 * Android CallScreeningService (API 29+):
 * Screens unknown incoming calls without breaking known contacts, offline ring,
 * or takeover calls from Cailin's Indian AI/Exotel number.
 */
class CailinCallScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            callDetails.callDirection != Call.Details.DIRECTION_INCOMING
        ) {
            respondToCall(callDetails, CallResponse.Builder().build())
            return
        }

        val controller = CailinController.get(this)
        val store = controller.aiCallScreeningStore
        val settings = store.currentSettings()
        val callerNumber = callDetails.handle?.schemeSpecificPart.orEmpty().trim()
        val isKnownContact = callerNumber.isNotBlank() &&
            ContactsHelper.lookupCallerName(this, callerNumber).isNotBlank()
        val isOnline = controller.networkMonitor.isOnline.value
        val isTakeoverAllowed = store.isTemporaryTakeoverAllowed(callerNumber)

        val decision = CallScreeningRules.evaluateIncomingCall(
            settings = settings,
            callerNumber = callerNumber,
            isKnownContact = isKnownContact,
            isOnline = isOnline,
            isTemporaryTakeoverAllowed = isTakeoverAllowed
        )

        DiagnosticLogger.log(
            "CallScreen",
            "Incoming '${callerNumber.takeLast(4).ifBlank { "unknown" }}' -> ${decision.type} (${decision.reason})"
        )

        if (settings.phase0TestMode && decision.type != ScreeningDecisionType.ALLOW_RING) {
            store.recordPhase0Event(
                callerNumber = callerNumber.ifBlank { "Unknown" },
                actionTaken = decision.type.name,
                note = "Phase 0 forwarding test triggered (${settings.forwardingMode.label})"
            )
        }

        if (decision.shouldSignalServer) {
            controller.aiCallScreeningClient.sendPreCallSignal(
                callerNumber = callerNumber,
                userName = controller.preferences.getUserName(),
                language = controller.preferences.getLanguage(),
                liveModel = controller.llmProviderStore.current().effectiveGeminiLiveModel()
            )
        }

        val response = when (decision.type) {
            ScreeningDecisionType.ALLOW_RING -> CallResponse.Builder().build()
            ScreeningDecisionType.REJECT_FOR_FORWARD -> CallResponse.Builder()
                .setDisallowCall(true)
                .setRejectCall(true)
                .setSkipNotification(false)
                .build()
            ScreeningDecisionType.SILENCE_FOR_FORWARD -> CallResponse.Builder()
                .setSilenceCall(true)
                .build()
        }

        respondToCall(callDetails, response)
    }

    companion object {
        fun isCallScreeningRoleHeld(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
            val rm = runCatching {
                context.getSystemService(Context.ROLE_SERVICE) as RoleManager
            }.getOrNull() ?: return false
            return rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) &&
                rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
        }

        fun createRequestRoleIntent(context: Context): Intent? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
            val rm = runCatching {
                context.getSystemService(Context.ROLE_SERVICE) as RoleManager
            }.getOrNull() ?: return null
            if (!rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) return null
            return rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)
        }
    }
}
