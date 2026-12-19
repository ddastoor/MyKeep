package com.example.google.contacts

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.result.contract.ActivityResultContract
import com.example.data.local.NoteContactEntity
import com.example.data.repository.NotesRepository

/** A person picked from Google Contacts. */
data class PickedContact(val lookupKey: String, val displayName: String, val phone: String)

/**
 * Opens the system contact picker for a phone number. The picker grants access to the one row the
 * user picks, so MyKeep needs no Contacts permission.
 */
class PickContactPhone : ActivityResultContract<Unit, Uri?>() {
    override fun createIntent(context: Context, input: Unit): Intent =
        Intent(Intent.ACTION_PICK).setType(ContactsContract.CommonDataKinds.Phone.CONTENT_TYPE)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == Activity.RESULT_OK) intent?.data else null
}

/**
 * @mentions of people from Google Contacts. Picking a person adds "@Name" to the note and links
 * the contact, so the person's page lists every note that mentions them, with one-tap call and
 * WhatsApp. Typing "@Name" for someone already linked in another note links them too.
 */
object ContactMentions {

    fun readPicked(context: Context, uri: Uri): PickedContact? = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
            ),
            null, null, null,
        )?.use { c ->
            if (!c.moveToFirst()) return@use null
            val name = c.getString(1).orEmpty().trim()
            if (name.isBlank()) return@use null
            PickedContact(lookupKey = c.getString(0) ?: "name:$name", displayName = name, phone = c.getString(2).orEmpty().trim())
        }
    }.getOrNull()

    fun mentionText(name: String): String = "@" + name.trim()

    /** [body] with "@Name" added at the end, unless it already mentions them. */
    fun appendMention(body: String, name: String): String {
        val mention = mentionText(name)
        if (body.contains(mention, ignoreCase = true)) return body
        return when {
            body.isBlank() -> mention
            body.endsWith("\n") || body.endsWith(" ") -> body + mention
            else -> "$body $mention"
        }
    }

    suspend fun link(repository: NotesRepository, noteId: String, contact: PickedContact) {
        repository.linkContact(
            NoteContactEntity(noteId = noteId, contactKey = contact.lookupKey, displayName = contact.displayName, phone = contact.phone)
        )
    }

    /**
     * People already known (linked in some note) whose "@Name" appears in [text]. The full name
     * always counts; "@First" counts when only one known person has that first name.
     */
    fun findKnownMentions(text: String, known: List<NoteContactEntity>): List<NoteContactEntity> {
        if (!text.contains('@')) return emptyList()
        val people = known.distinctBy { it.contactKey }
        val byFirst = people.groupBy { it.displayName.substringBefore(' ').lowercase() }
        return people.filter { person ->
            val full = Regex("@" + Regex.escape(person.displayName) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
            val first = person.displayName.substringBefore(' ')
            val firstUnique = byFirst[first.lowercase()]?.size == 1 && first != person.displayName
            val short = Regex("@" + Regex.escape(first) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
            full.containsMatchIn(text) || (firstUnique && short.containsMatchIn(text))
        }
    }

    /** Digits for wa.me: WhatsApp wants the number with country code, without "+" or spaces. */
    fun whatsAppDigits(phone: String): String? {
        val digits = phone.filter { it.isDigit() }
        return digits.takeIf { it.length >= 7 }
    }

    fun dialIntent(phone: String): Intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(phone)))

    fun whatsAppIntent(phone: String): Intent? =
        whatsAppDigits(phone)?.let { Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$it")) }

    fun openContactIntent(lookupKey: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_LOOKUP_URI, lookupKey))
}
