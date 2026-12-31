package com.jarvis.assistant.automation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.TelecomManager
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.jarvis.assistant.device.CallerLookup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The call secretary's ears: the system asks JARVIS who is calling before the phone rings,
 * and JARVIS answers with one [CallResponse] — ring, cut, or cut-and-text — and nothing more.
 *
 * Screening only. This service never answers a call. (Declining one outright, silently, is
 * the "cut" above.) The verdicts come from [CallPolicy] in `:engine`, the only place the
 * rules exist; this class is hands and eyes.
 *
 * Two invariants outrank every feature here:
 *  - **Fail open.** Any failure anywhere means "let it ring normally" — a hiccup in JARVIS
 *    must never eat a real phone call.
 *  - **Off means off.** With the operator's switch off, the service returns the default
 *    response and writes nothing at all.
 */
class CallScreeningService : CallScreeningService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onScreenCall(details: Call.Details) {
        val response = try {
            screen(details)
        } catch (t: Throwable) {
            // Fail open: the phone rings exactly as if JARVIS were not here.
            CallResponse.Builder().build()
        }
        respondToCall(details, response)
    }

    private fun screen(details: Call.Details): CallResponse {
        val plain = CallResponse.Builder().build()
        if (details.callDirection != Call.Details.DIRECTION_INCOMING) return plain
        if (!CallSecretaryPrefs.enabled(this)) return plain

        val rawNumber = details.handle?.schemeSpecificPart ?: ""
        val resolved = CallerLookup.resolve(this, rawNumber)
        val recent = CallLogStore.recentCount(this, rawNumber, RECENT_WINDOW_MS)
        var score = CallPolicy.spamScore(rawNumber, resolved.isContact, recent)
        if (!CallSecretaryPrefs.blockSpam(this)) score = 0
        val caller = CallerInfo(
            number = rawNumber.filter { it.isDigit() },
            displayName = resolved.name,
            isContact = resolved.isContact,
            isStarred = resolved.isStarred,
            isEmergency = CallerLookup.isEmergencyNumber(rawNumber),
            spamScore = score,
        )
        val decision = CallPolicy.decide(
            caller = caller,
            secretaryEnabled = true,
            focusWindowActive = CallSecretaryPrefs.focusActive(this),
            talkTier = CallPolicy.TIER_SCREEN,
        )
        CallLogStore.append(
            this,
            CallSummary(
                at = System.currentTimeMillis(),
                number = caller.number,
                name = caller.displayName,
                kind = kindOf(caller),
                decision = decision.kind.name,
                reason = decision.reason,
            ),
        )

        return when (decision.kind) {
            CallDecisionKind.REJECT_SPAM -> CallResponse.Builder()
                .setRejectCall(true)
                .setSkipNotification(true)
                .setSkipCallLog(true)
                .build()

            CallDecisionKind.DECLINE_WITH_MESSAGE -> {
                textBack(caller)
                CallResponse.Builder()
                    .setRejectCall(true)
                    .setSkipNotification(true)
                    .setSkipCallLog(false)
                    .build()
            }

            // BYPASS_RING and ANNOUNCE_AND_RING — and TAKE_MESSAGE until the talk tier ships:
            // the phone rings normally and call routines get their turn while it does.
            else -> {
                fireCallRoutines(caller)
                plain
            }
        }
    }

    /** The words after a focus-hours decline. The decline itself is the response above. */
    private fun textBack(caller: CallerInfo) {
        if (caller.number.isEmpty()) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        CallActions.sendSms(this, caller.number, CallSecretaryPrefs.declineText(this))
    }

    /**
     * Runs the operator's ON INCOMING CALL routines for this caller.
     *
     * A routine fires here only when its steps' own conditions pass for this caller — that
     * is what keeps the two built-in announce presets (unknown callers, starred family)
     * from racing each other: exactly the right one speaks. Block steps never gate a
     * routine at this level, because the engine evaluates their IF/ELSE itself.
     */
    private fun fireCallRoutines(caller: CallerInfo) {
        val workflows = try {
            AutomationStore.load(this).filter {
                it.enabled && it.trigger.kind == TriggerKind.INCOMING_CALL
            }
        } catch (t: Throwable) {
            emptyList()
        }
        if (workflows.isEmpty()) return
        val matching = workflows.filter { workflow ->
            workflow.steps.all { step ->
                if (step.action.blocks) {
                    true
                } else {
                    val condition = step.condition
                    condition == null ||
                        ConditionEvaluator.evaluate(this, condition, caller).passed
                }
            }
        }
        if (matching.isEmpty()) return
        scope.launch {
            for (workflow in matching) {
                var waited = 0L
                while (AutomationEngine.isBusy && waited < MAX_WAIT_MS) {
                    delay(250L)
                    waited += 250L
                }
                if (!AutomationEngine.isBusy) {
                    AutomationEngine.runForIncomingCall(this@CallScreeningService, workflow, caller)
                }
            }
        }
    }

    private fun kindOf(caller: CallerInfo): String = when {
        caller.isEmergency -> "emergency"
        caller.isStarred -> "starred"
        caller.isContact -> "contact"
        caller.number.isEmpty() -> "withheld"
        else -> "unknown"
    }

    private companion object {
        const val RECENT_WINDOW_MS = 24L * 60L * 60L * 1000L
        const val MAX_WAIT_MS = 30_000L
    }
}

/**
 * The two physical acts behind every decline, shared by the screening service and the
 * DECLINE_* routine steps so each is implemented exactly once.
 */
internal object CallActions {

    /** Ends the ringing call. Needs ANSWER_PHONE_CALLS; says false honestly when refused. */
    fun endCall(context: Context): Boolean {
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ANSWER_PHONE_CALLS,
            ) != PackageManager.PERMISSION_GRANTED
        ) return false
        val telecom = context.getSystemService(TelecomManager::class.java) ?: return false
        return try {
            telecom.endCall()
        } catch (t: Throwable) {
            false
        }
    }

    /** Sends one SMS. The caller checks SEND_SMS first; this only reports whether it went. */
    fun sendSms(context: Context, number: String, message: String): Boolean {
        val manager: SmsManager? = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION") SmsManager.getDefault()
            }
        } catch (t: Throwable) {
            null
        }
        if (manager == null) return false
        return try {
            manager.sendTextMessage(number, null, message, null, null)
            true
        } catch (t: Throwable) {
            false
        }
    }
}
