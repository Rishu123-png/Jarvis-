package com.jarvis.assistant.ui.screens

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.jarvis.assistant.automation.AutomationStore
import com.jarvis.assistant.automation.CallLogStore
import com.jarvis.assistant.automation.CallPolicy
import com.jarvis.assistant.automation.CallSecretaryPrefs
import com.jarvis.assistant.automation.ConditionEvaluator
import com.jarvis.assistant.automation.decisionLabel
import com.jarvis.assistant.automation.RoutineLinks
import com.jarvis.assistant.ui.components.HudChip
import com.jarvis.assistant.ui.components.HudPanel
import com.jarvis.assistant.ui.theme.Amber
import com.jarvis.assistant.ui.theme.ChipShape
import com.jarvis.assistant.ui.theme.ElectricCyan
import com.jarvis.assistant.ui.theme.HudType
import com.jarvis.assistant.ui.theme.PanelNavy
import com.jarvis.assistant.ui.theme.StatusGreen
import com.jarvis.assistant.ui.theme.TextMuted
import com.jarvis.assistant.ui.theme.TextPrimary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Call Secretary: who screens a call, when strangers get texted back, and the record of it.
 *
 * Everything here is opt-in and says so. The master switch defaults off; the screening role
 * is the system's own dialog, asked for only when the operator taps the button; the SMS and
 * phone permissions are requested one at a time, each with its reason attached. Nothing on
 * this screen can be switched on behind the operator's back — that is the feature.
 */
@Composable
fun CallSecretaryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }

    var enabled by remember { mutableStateOf(CallSecretaryPrefs.enabled(context)) }
    var blockSpam by remember { mutableStateOf(CallSecretaryPrefs.blockSpam(context)) }
    var focusOn by remember { mutableStateOf(CallSecretaryPrefs.focusEnabled(context)) }
    var windowDraft by remember { mutableStateOf(CallSecretaryPrefs.focusWindow(context)) }
    var declineDraft by remember { mutableStateOf(CallSecretaryPrefs.declineText(context)) }
    var note by remember { mutableStateOf<String?>(null) }
    var screeningHeld by remember { mutableStateOf(isScreeningApp(context)) }
    var contactsGranted by remember {
        mutableStateOf(hasPermission(context, Manifest.permission.READ_CONTACTS))
    }
    var smsGranted by remember {
        mutableStateOf(hasPermission(context, Manifest.permission.SEND_SMS))
    }
    var phoneGranted by remember {
        mutableStateOf(hasPermission(context, Manifest.permission.ANSWER_PHONE_CALLS))
    }

    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        screeningHeld = isScreeningApp(context)
        refresh++
        note = if (screeningHeld) {
            "JARVIS is now the screening app. Turn the secretary on below to arm it."
        } else {
            "Screening app not granted — JARVIS cannot hear calls ring yet."
        }
    }
    val contactsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        contactsGranted = hasPermission(context, Manifest.permission.READ_CONTACTS)
        note = if (contactsGranted) {
            "Contacts on — callers will be named from your address book."
        } else {
            "Contacts off — every caller reads as an unknown number."
        }
    }
    val smsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        smsGranted = hasPermission(context, Manifest.permission.SEND_SMS)
        note = if (smsGranted) {
            "SMS on — focus-hours decline texts will send."
        } else {
            "SMS off — strangers are still declined in focus hours, just silently."
        }
    }
    val phoneLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        phoneGranted = hasPermission(context, Manifest.permission.ANSWER_PHONE_CALLS)
        note = if (phoneGranted) {
            "Phone permission on — DECLINE CALL steps can end a ringing call."
        } else {
            "Phone permission off — DECLINE CALL steps will say so and do nothing."
        }
    }

    val recent = remember(refresh) { CallLogStore.load(context).take(8) }
    val windowOk = ConditionEvaluator.parseWindow(windowDraft) != null

    ModuleScaffold(
        title = "CALL SECRETARY",
        subtitle = "screen · announce · decline",
        accent = ElectricCyan,
        statusLabel = "OPERATOR",
        onBack = onBack,
    ) {
        note?.let { message ->
            Text(
                text = message,
                style = HudType.valueSmall,
                color = Amber,
            )
            Spacer(Modifier.height(10.dp))
        }

        // ---------------------------------------------------------------- screening app
        HudPanel(
            label = "SCREENING APP",
            accent = if (screeningHeld) StatusGreen else Amber,
            trailing = {
                HudChip(
                    text = if (screeningHeld) "READY" else "NOT SET",
                    accent = if (screeningHeld) StatusGreen else Amber,
                )
            },
        ) {
            Text(
                text = "Android has one doorbell brain: the app named as call screening. " +
                    "JARVIS answers that doorbell — who is calling, junk or kin — before the " +
                    "phone rings. It never answers the call itself.",
                style = HudType.valueSmall,
                color = TextMuted,
            )
            if (!screeningHeld) {
                Spacer(Modifier.height(10.dp))
                ActionKey("MAKE JARVIS THE SCREENING APP") {
                    val intent = try {
                        context.getSystemService(RoleManager::class.java)
                            ?.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)
                    } catch (t: Throwable) {
                        null
                    }
                    if (intent != null) {
                        roleLauncher.launch(intent)
                    } else {
                        note = "This phone does not offer the screening role."
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // ---------------------------------------------------------------- secretary
        HudPanel(
            label = "SECRETARY",
            accent = if (enabled) StatusGreen else TextMuted,
            trailing = {
                HudChip(
                    text = if (enabled) "ON" else "OFF",
                    accent = if (enabled) StatusGreen else TextMuted,
                )
            },
        ) {
            ToggleRow(
                label = "Call secretary",
                note = "Screens every call before it rings. Off, the phone behaves exactly as usual.",
                on = enabled,
            ) { value ->
                CallSecretaryPrefs.setEnabled(context, value)
                enabled = value
            }
            ToggleRow(
                label = "Block likely spam",
                note = "Unknown numbers with a high spam score are cut silently, before a ring.",
                on = blockSpam,
            ) { value ->
                CallSecretaryPrefs.setBlockSpam(context, value)
                blockSpam = value
            }
        }

        Spacer(Modifier.height(12.dp))

        // ---------------------------------------------------------------- focus hours
        HudPanel(
            label = "FOCUS HOURS",
            accent = if (focusOn) StatusGreen else TextMuted,
            trailing = {
                HudChip(
                    text = if (focusOn) "ON" else "OFF",
                    accent = if (focusOn) StatusGreen else TextMuted,
                )
            },
        ) {
            ToggleRow(
                label = "Decline strangers in focus hours",
                note = "Inside the window, unknown callers are declined and texted back. Contacts still ring.",
                on = focusOn,
            ) { value ->
                CallSecretaryPrefs.setFocusEnabled(context, value)
                focusOn = value
            }
            Spacer(Modifier.height(6.dp))
            FieldBox {
                BasicTextField(
                    value = windowDraft,
                    onValueChange = { windowDraft = it.take(11) },
                    singleLine = true,
                    textStyle = HudType.value.copy(fontSize = 12.sp, color = TextPrimary),
                    cursorBrush = SolidColor(ElectricCyan),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (windowOk) {
                    "FORMAT HH:MM-HH:MM — A WINDOW PAST MIDNIGHT, LIKE 23:00-07:00, WRAPS AROUND"
                } else {
                    "THAT WINDOW DOES NOT PARSE — IT NEEDS HH:MM-HH:MM, LIKE 23:00-07:00"
                },
                style = HudType.label.copy(fontSize = 8.sp, letterSpacing = 1.sp),
                color = if (windowOk) TextMuted else Amber,
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ActionKey("NIGHT 23–07") {
                    windowDraft = CallSecretaryPrefs.DEFAULT_FOCUS_WINDOW
                    CallSecretaryPrefs.setFocusWindow(context, windowDraft)
                    note = "Night focus window saved."
                }
                Spacer(Modifier.width(8.dp))
                ActionKey("WORKDAY 9–6") {
                    windowDraft = WORKDAY_WINDOW
                    CallSecretaryPrefs.setFocusWindow(context, windowDraft)
                    note = "Workday focus window saved."
                }
                Spacer(Modifier.width(8.dp))
                ActionKey("SAVE WINDOW") {
                    if (windowOk) {
                        CallSecretaryPrefs.setFocusWindow(context, windowDraft)
                        note = "Focus window saved: $windowDraft."
                    } else {
                        note = "That window does not parse — nothing was saved."
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // ---------------------------------------------------------------- decline text
        HudPanel(label = "DECLINE TEXT", accent = TextMuted) {
            Text(
                text = "Sent to a stranger declined in focus hours. The first line says a " +
                    "machine answered — that disclosure is not editable away.",
                style = HudType.valueSmall,
                color = TextMuted,
            )
            Spacer(Modifier.height(8.dp))
            FieldBox {
                BasicTextField(
                    value = declineDraft,
                    onValueChange = { declineDraft = it.take(300) },
                    maxLines = 5,
                    textStyle = HudType.value.copy(fontSize = 12.sp, color = TextPrimary),
                    cursorBrush = SolidColor(ElectricCyan),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ActionKey("SAVE TEXT") {
                    CallSecretaryPrefs.setDeclineText(context, declineDraft)
                    note = "Decline text saved."
                }
                Spacer(Modifier.width(8.dp))
                ActionKey("DRIVING TEXT") {
                    declineDraft = DRIVING_TEXT
                    CallSecretaryPrefs.setDeclineText(context, declineDraft)
                    note = "Driving text saved — strangers will be told you are driving."
                }
                Spacer(Modifier.width(8.dp))
                ActionKey("RESET") {
                    declineDraft = CallPolicy.DEFAULT_DECLINE_TEXT
                    CallSecretaryPrefs.setDeclineText(context, declineDraft)
                    note = "Decline text reset to the default."
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // ---------------------------------------------------------------- permissions
        HudPanel(label = "PERMISSIONS", accent = TextMuted) {
            PermRow(
                label = "READ CONTACTS",
                note = "Names callers from your address book; starred family always rings through.",
                granted = contactsGranted,
            ) { contactsLauncher.launch(Manifest.permission.READ_CONTACTS) }
            PermRow(
                label = "SEND SMS",
                note = "Texts a declined stranger back in focus hours. Optional — declining works without it.",
                granted = smsGranted,
            ) { smsLauncher.launch(Manifest.permission.SEND_SMS) }
            PermRow(
                label = "ANSWER PHONE CALLS",
                note = "Lets a DECLINE CALL routine step end a ringing call itself.",
                granted = phoneGranted,
            ) { phoneLauncher.launch(Manifest.permission.ANSWER_PHONE_CALLS) }
        }

        Spacer(Modifier.height(12.dp))

        // ---------------------------------------------------------------- share
        HudPanel(label = "SHARE", accent = TextMuted) {
            Text(
                text = "The ANNOUNCE · UNKNOWN CALLERS routine travels as a jarvis:// link — " +
                    "paste it in any chat and a JARVIS phone opens it. QR codes need a barcode " +
                    "library this build does not ship yet; the link works everywhere today.",
                style = HudType.valueSmall,
                color = TextMuted,
            )
            Spacer(Modifier.height(8.dp))
            ActionKey("SHARE ROUTINE LINK") {
                val workflow = AutomationStore.load(context)
                    .firstOrNull { it.id == "preset-call-unknown" }
                if (workflow == null) {
                    note = "No call routine to share yet."
                } else {
                    try {
                        RoutineLinks.share(context, workflow)
                    } catch (t: Throwable) {
                        note = "Sharing is not available right now."
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // ---------------------------------------------------------------- recent calls
        HudPanel(
            label = "RECENT CALLS",
            accent = TextMuted,
            trailing = {
                HudChip(text = "${recent.size}", accent = TextMuted)
            },
        ) {
            if (recent.isEmpty()) {
                Text(
                    text = "No calls screened yet. The notebook fills itself once the secretary is on.",
                    style = HudType.valueSmall,
                    color = TextMuted,
                )
            } else {
                recent.forEach { entry ->
                    val who = entry.name.ifBlank { entry.number.ifBlank { "Withheld number" } }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = TIME_FORMAT.format(Date(entry.at)),
                            style = HudType.label.copy(fontSize = 8.sp, letterSpacing = 0.8.sp),
                            color = TextMuted,
                            modifier = Modifier.width(86.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = who,
                                style = HudType.value.copy(fontSize = 11.sp),
                                color = TextPrimary,
                            )
                            Text(
                                text = "${entry.decisionLabel()} · ${entry.reason}",
                                style = HudType.label.copy(fontSize = 8.sp, letterSpacing = 0.8.sp),
                                color = TextMuted,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Text(
            text = "Emergency numbers (112/911) and starred family always ring straight " +
                "through — no setting in JARVIS can change that. JARVIS screens calls; " +
                "it does not answer them.",
            style = HudType.label.copy(fontSize = 8.sp, letterSpacing = 1.sp),
            color = TextMuted,
        )
    }
}

@Composable
private fun ToggleRow(
    label: String,
    note: String,
    on: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle(!on) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = HudType.value.copy(fontSize = 12.sp),
                color = TextPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = note,
                style = HudType.label.copy(fontSize = 8.sp, letterSpacing = 1.sp),
                color = TextMuted,
            )
        }
        Spacer(Modifier.width(10.dp))
        HudChip(
            text = if (on) "ON" else "OFF",
            accent = if (on) StatusGreen else TextMuted,
        )
    }
}

@Composable
private fun PermRow(
    label: String,
    note: String,
    granted: Boolean,
    onGrant: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = HudType.value.copy(fontSize = 12.sp),
                color = TextPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = note,
                style = HudType.label.copy(fontSize = 8.sp, letterSpacing = 1.sp),
                color = TextMuted,
            )
        }
        Spacer(Modifier.width(10.dp))
        if (granted) {
            HudChip(text = "ON", accent = StatusGreen)
        } else {
            ActionKey("GRANT") { onGrant() }
        }
    }
}

/** A tappable outlined key, in the same visual language as the advanced screen's keypad. */
@Composable
private fun ActionKey(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .background(PanelNavy.copy(alpha = 0.9f), ChipShape)
            .border(1.dp, ElectricCyan.copy(alpha = 0.25f), ChipShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = HudType.label.copy(fontSize = 9.sp, letterSpacing = 1.4.sp),
            color = ElectricCyan,
        )
    }
}

/** The bordered nest a text field sits in, on every settings screen. */
@Composable
private fun FieldBox(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(PanelNavy.copy(alpha = 0.9f), ChipShape)
            .border(1.dp, ElectricCyan.copy(alpha = 0.35f), ChipShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        content()
    }
}

private fun hasPermission(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun isScreeningApp(context: Context): Boolean = try {
    context.getSystemService(RoleManager::class.java)
        ?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true
} catch (t: Throwable) {
    false
}

private const val WORKDAY_WINDOW = "09:00-18:00"

/** The driving preset: one tap and strangers are told, honestly, why nobody picked up. */
private const val DRIVING_TEXT =
    "Namaste, main JARVIS hoon — sahab abhi drive kar rahe hain aur phone nahi utha sakte. " +
        "Gaadi rukte hi aapka message unhe mil jayega."

private val TIME_FORMAT = SimpleDateFormat("dd MMM · HH:mm", Locale.US)
