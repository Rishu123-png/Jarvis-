package com.jarvis.assistant.device

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.ContactsContract

/**
 * Turns a ringing number into the facts the call policy needs: whose number it is, whether
 * it is in the address book at all, and whether it is one of the starred few.
 *
 * Reads only — the address book is the operator's own verdict about who matters, and this
 * lookup never writes to it. Every failure (no permission, no match, a provider that
 * grumbles) reads as "unknown", never as a guess in either direction.
 */
object CallerLookup {

    data class Resolved(
        val name: String = "",
        val isContact: Boolean = false,
        val isStarred: Boolean = false,
    )

    private val EMERGENCY_NUMBERS = setOf("112", "911", "999", "000")

    /** Emergency numbers are never machine-handled, whatever every other flag says. */
    fun isEmergencyNumber(rawNumber: String): Boolean =
        rawNumber.filter { it.isDigit() } in EMERGENCY_NUMBERS

    fun resolve(context: Context, rawNumber: String): Resolved {
        val digits = rawNumber.filter { it.isDigit() }
        if (digits.isEmpty()) return Resolved()
        return try {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                digits,
            )
            context.contentResolver.query(
                uri,
                arrayOf(
                    ContactsContract.PhoneLookup.DISPLAY_NAME,
                    ContactsContract.PhoneLookup.CONTACT_ID,
                ),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) {
                    Resolved()
                } else {
                    val name = cursor.getString(0) ?: ""
                    val contactId = cursor.getLong(1)
                    Resolved(
                        name = name,
                        isContact = true,
                        isStarred = isStarred(context, contactId),
                    )
                }
            } ?: Resolved()
        } catch (t: Throwable) {
            // No contacts permission, or the provider refused: honestly unknown.
            Resolved()
        }
    }

    /** Starred is a flag on the contact row, one hop past the phone-number lookup. */
    private fun isStarred(context: Context, contactId: Long): Boolean {
        if (contactId <= 0L) return false
        val uri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contactId)
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.Contacts.STARRED),
                null,
                null,
                null,
            )?.use { cursor ->
                cursor.moveToFirst() && cursor.getInt(0) != 0
            } ?: false
        } catch (t: Throwable) {
            false
        }
    }
}
