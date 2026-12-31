package com.jarvis.assistant.voice

import com.jarvis.assistant.automation.ActionRisk
import com.jarvis.assistant.automation.ActionType
import java.util.Locale

/**
 * The only things that wait for a yes.
 *
 * Everything else runs the moment it is said. These few do not, because a misheard word cannot be
 * taken back: a call that was placed, a message that reached someone, a contact or an event that was
 * written into the phone, a file fetched from an address nobody checked, a photo taken of whatever
 * was in front of the camera, a tap or typed text driven into another app, or a shell command.
 *
 * This used to be a shorter list, and the routine runner asked about a *different*, longer one
 * (`ActionType.sensitive`) — so the same action was gated in a saved routine and ungated when
 * spoken. The line now is deliberately drawn by consequence, not by friction: reversible,
 * on-screen-until-you-tap things (opening an app, a dialer, a share sheet, navigation) still run
 * at once, and everything that leaves the phone, writes a record, captures, drives another app's
 * UI, or runs a shell command waits. Shell is the inverted case: the small allowlist of known
 * switch-flips in [SAFE_SHELL_PREFIXES] runs at once, and every other command asks — a substring
 * blocklist of "final" words was bypassable with `rm -r -f`, tabs, or `svc power reboot`.
 *
 * The check is on the planned step, before anything runs, so the question is asked once and the plan
 * is stored whole. There is no second guess after the yes.
 */
object ConfirmPolicy {

    /** Irreversible, external, capturing, or UI-driving by nature: always wait for a yes. */
    private val ALWAYS_ASK = setOf(
        ActionType.CALL_CONTACT,
        ActionType.DIAL_NUMBER,
        ActionType.MESSAGE,
        ActionType.MESSAGE_REPLY,
        ActionType.CONTACT_ADD,
        ActionType.CALENDAR_ADD,
        ActionType.DOWNLOAD,
        ActionType.WEBHOOK,
        ActionType.DEEP_LINK,
        ActionType.CAPTURE_PHOTO,
        ActionType.SCREENSHOT,
        ActionType.RECORD_NOTE,
        ActionType.PRESS_TEXT,
        ActionType.TYPE_TEXT,
        ActionType.GLOBAL_ACTION,
    )

    /** Shell is allowed in full, but these words cannot be undone. Kept for the question's wording. */
    private val FINAL_SHELL = listOf(
        "master_clear",
        "master clear",
        "pm clear",
        "reboot",
        "fastboot",
        "recovery",
        "rm -rf",
        "format ",
        "factory",
        "wipe",
        "uninstall",
    )

    /**
     * The shell commands that may run without asking: the exact switch-flips JARVIS itself issues
     * for Wi-Fi, data, Bluetooth, airplane mode and brightness, plus read-only queries. Prefix
     * match on the trimmed, lowercased command. Anything else — including a compound command that
     * merely *starts* with a safe one and continues with `;` or `&&` into something else — asks.
     */
    private val SAFE_SHELL_PREFIXES = listOf(
        "settings get",
        "getprop",
        "svc wifi enable",
        "svc wifi disable",
        "svc data enable",
        "svc data disable",
        "cmd wifi ",
        "cmd bluetooth ",
        "settings put global airplane_mode_on",
        "settings put system screen_brightness",
    )

    fun needsAsking(action: ActionType, param: String): Boolean =
        action in ALWAYS_ASK ||
            (action == ActionType.SHELL && !shellIsSafe(param))

    /** True for the allowlisted switch-flips and read-only queries above. Compound commands ask. */
    fun shellIsSafe(command: String): Boolean {
        val text = command.trim().lowercase(Locale.US)
        if (text.isEmpty()) return false
        if (text.contains(';') || text.contains("&&") || text.contains("||") || text.contains('`')) {
            return false
        }
        return SAFE_SHELL_PREFIXES.any { text == it || text.startsWith("$it ") || text.startsWith(it) }
    }

    fun shellIsFinal(command: String): Boolean {
        val text = command.lowercase(Locale.US)
        return FINAL_SHELL.any { text.contains(it) }
    }

    /** The first step that needs a yes, if any. */
    fun firstAskable(steps: List<PlannedStep>): PlannedStep? =
        steps.firstOrNull { needsAsking(it.action, it.param) }

    /**
     * One short sentence the operator can answer. Kept at a handful of words so it is spoken before
     * the person has moved on, and phrased so "yes" is the only thing it invites.
     */
    fun question(step: PlannedStep, lang: Lang): String {
        val hindi = lang == Lang.HI
        val hinglish = lang == Lang.HINGLISH

        return when (step.action) {
            ActionType.CALL_CONTACT -> {
                val name = step.param.trim().take(40)
                when {
                    hindi -> "$name को कॉल करूँ? हाँ कहिए।"
                    hinglish -> "$name ko call karun? Haan kahiye."
                    else -> "Call $name? Say yes to call."
                }
            }

            ActionType.DIAL_NUMBER -> {
                val number = step.param.trim().take(24)
                when {
                    hindi -> "$number डायल करूँ? हाँ कहिए।"
                    hinglish -> "$number dial karun? Haan kahiye."
                    else -> "Dial $number? Say yes to dial."
                }
            }

            ActionType.MESSAGE, ActionType.MESSAGE_REPLY -> {
                val parts = step.param.split('|')
                val app = if (step.action == ActionType.MESSAGE) {
                    parts.getOrNull(0)?.trim().orEmpty().ifBlank { "message" }
                } else {
                    ""
                }
                val who = parts.getOrNull(1)?.trim().orEmpty().ifBlank { parts.firstOrNull()?.trim().orEmpty() }.take(30)
                val text = parts.getOrNull(2)?.trim().orEmpty().take(40)
                val to = who.ifBlank { "them" }
                when {
                    hindi -> "$to को" + (if (app.isNotBlank()) " $app पर" else "") +
                        (if (text.isNotBlank()) " \"$text\"" else " संदेश") + " भेजूँ? हाँ कहिए।"
                    hinglish -> "$to ko" + (if (app.isNotBlank()) " $app par" else "") +
                        (if (text.isNotBlank()) " \"$text\"" else " message") + " bhejun? Haan kahiye."
                    else -> "Send" + (if (text.isNotBlank()) " \"$text\"" else " a message") +
                        " to $to" + (if (app.isNotBlank()) " on $app" else "") + "? Say yes to send."
                }
            }

            ActionType.CONTACT_ADD -> {
                val name = step.param.split('|').firstOrNull()?.trim().orEmpty().take(30).ifBlank { "this person" }
                when {
                    hindi -> "$name को संपर्क में सहेजूँ? हाँ कहिए।"
                    hinglish -> "$name ko contact mein save karun? Haan kahiye."
                    else -> "Save $name as a contact? Say yes to save."
                }
            }

            ActionType.CALENDAR_ADD -> {
                val title = step.param.split('|').getOrNull(1)?.trim().orEmpty().take(40)
                    .ifBlank { step.param.trim().take(40) }
                when {
                    hindi -> "\"$title\" कैलेंडर में जोड़ूँ? हाँ कहिए।"
                    hinglish -> "\"$title\" calendar mein add karun? Haan kahiye."
                    else -> "Add \"$title\" to your calendar? Say yes to add."
                }
            }

            ActionType.DOWNLOAD, ActionType.WEBHOOK, ActionType.DEEP_LINK -> {
                val where = step.param.split('|').firstOrNull()?.trim().orEmpty().take(60)
                when {
                    hindi -> "क्या मैं $where खोलूँ? हाँ कहिए।"
                    hinglish -> "Kya main $where kholun? Haan kahiye."
                    else -> "Fetch $where? Say yes to fetch it."
                }
            }

            ActionType.CAPTURE_PHOTO, ActionType.SCREENSHOT, ActionType.RECORD_NOTE -> {
                when {
                    hindi -> "क्या मैं तस्वीर लूँ? हाँ कहिए।"
                    hinglish -> "Kya main tasveer lun? Haan kahiye."
                    else -> "Capture that? Say yes to capture it."
                }
            }

            ActionType.PRESS_TEXT, ActionType.TYPE_TEXT, ActionType.GLOBAL_ACTION -> {
                val what = step.param.trim().take(40).ifBlank { step.action.label }
                when {
                    hindi -> "क्या मैं स्क्रीन पर \"$what\" करूँ? हाँ कहिए।"
                    hinglish -> "Kya main screen par \"$what\" karun? Haan kahiye."
                    else -> "Do \"$what\" on screen? Say yes to continue."
                }
            }

            ActionType.SHELL -> {
                val command = step.param.trim().take(60)
                // A command that wipes or reboots cannot be answered with "sorry, undo". Saying so
                // before the yes is the whole difference between a gate and a formality.
                if (shellIsFinal(step.param)) {
                    when {
                        hindi -> "यह कमांड चलाऊँ: $command ? यह वापस नहीं आएगा। हाँ कहिए।"
                        hinglish -> "Yeh command chalaun: $command ? Ye wapas nahi aayega. Haan kahiye."
                        else -> "Run \"$command\"? " +
                            ActionRisk.consequence(ActionRisk.IRREVERSIBLE) + " Say yes to run it."
                    }
                } else {
                    when {
                        hindi -> "यह कमांड चलाऊँ: $command ? हाँ कहिए।"
                        hinglish -> "Yeh command chalaun: $command ? Haan kahiye."
                        else -> "Run \"$command\"? Say yes to run it."
                    }
                }
            }

            else -> when {
                hindi -> "कर दूँ? हाँ कहिए।"
                hinglish -> "Kar dun? Haan kahiye."
                else -> "Shall I do that? Say yes."
            }
        }
    }
}
