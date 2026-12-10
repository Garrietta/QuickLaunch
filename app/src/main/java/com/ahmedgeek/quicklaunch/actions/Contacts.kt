package com.ahmedgeek.quicklaunch.actions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.provider.ContactsContract
import android.util.Log
import com.ahmedgeek.quicklaunch.Bg
import com.ahmedgeek.quicklaunch.search.Match

/** A person with what the actions can use: numbers to call or text, addresses to email. */
class Contact(
    val id: Long,
    val lookupKey: String,
    val name: String,
    val photoUri: String?,
    val starred: Boolean,
    val phones: List<Phone>,
    val emails: List<String>,
) {
    class Phone(val number: String, val label: String)

    val match = Match.Target(name)
    val key: String get() = "contact|$id"
}

/**
 * All contacts with a phone number or email, held in memory and matched synchronously like apps.
 * Loaded on the background thread when the panel first opens with the permission granted, and reloaded
 * when the contacts provider changes.
 */
class ContactsIndex(context: Context) {
    private val appContext = context.applicationContext

    @Volatile
    var contacts: List<Contact> = emptyList()
        private set

    /** Main thread: called when a (re)load published new contacts. */
    var listener: (() -> Unit)? = null

    @Volatile
    private var loaded = false
    private var observing = false

    fun permitted(): Boolean =
        appContext.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Main thread. Starts a load the first time (and after a permission grant); cheap otherwise. */
    fun ensureLoaded() {
        if (loaded || !permitted()) return
        loaded = true
        if (!observing) {
            observing = true
            try {
                appContext.contentResolver.registerContentObserver(
                    ContactsContract.Contacts.CONTENT_URI, true,
                    object : ContentObserver(Bg.main) {
                        override fun onChange(selfChange: Boolean) {
                            Bg.main.removeCallbacks(reload)
                            Bg.main.postDelayed(reload, 2000)
                        }
                    },
                )
            } catch (e: SecurityException) {
                Log.w(TAG, "contacts observer refused", e)
            }
        }
        Bg.bg.post { load() }
    }

    private val reload = Runnable { Bg.bg.post { load() } }

    private fun load() {
        if (!permitted()) return
        val byId = LinkedHashMap<Long, Builder>()
        try {
            appContext.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf("contact_id", "lookup", "display_name", "mimetype", "data1", "data2", "data3", "photo_thumb_uri", "starred"),
                "mimetype IN (?, ?) AND data1 IS NOT NULL",
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,
                    ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE,
                ),
                "display_name COLLATE NOCASE ASC",
            )?.use { c ->
                val res = appContext.resources
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val name = c.getString(2) ?: continue
                    val b = byId.getOrPut(id) {
                        Builder(id, c.getString(1) ?: "", name, c.getString(7), c.getInt(8) != 0)
                    }
                    val data = c.getString(4)?.trim().orEmpty()
                    if (data.isEmpty()) continue
                    if (c.getString(3) == ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE) {
                        val type = if (c.isNull(5)) 0 else c.getInt(5)
                        val label = ContactsContract.CommonDataKinds.Phone.getTypeLabel(res, type, c.getString(6)).toString()
                        if (b.phones.none { digits(it.number) == digits(data) }) b.phones.add(Contact.Phone(data, label))
                    } else {
                        if (b.emails.none { it.equals(data, ignoreCase = true) }) b.emails.add(data)
                    }
                }
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "contacts load failed", e)
            return
        }
        val list = byId.values.map { Contact(it.id, it.lookup, it.name, it.photo, it.starred, it.phones, it.emails) }
        contacts = list
        Bg.main.post { listener?.invoke() }
    }

    private class Builder(val id: Long, val lookup: String, val name: String, val photo: String?, val starred: Boolean) {
        val phones = ArrayList<Contact.Phone>(2)
        val emails = ArrayList<String>(1)
    }

    enum class Need { PHONE, EMAIL, ANY }

    /** Best matches for a typed name, best first; an empty query returns starred contacts. */
    fun search(normalizedQuery: String, need: Need, max: Int): List<Contact> {
        val all = contacts
        val q = normalizedQuery.trim()
        if (q.isEmpty()) return all.filter { it.starred && has(it, need) }.take(max)
        val scored = ArrayList<Pair<Int, Contact>>()
        for (c in all) {
            if (!has(c, need)) continue
            var s = Match.score(c.match, q)
            if (s == Match.NONE) continue
            if (c.starred) s += 50
            scored.add(s to c)
        }
        scored.sortByDescending { it.first }
        return scored.take(max).map { it.second }
    }

    private fun has(c: Contact, need: Need) = when (need) {
        Need.PHONE -> c.phones.isNotEmpty()
        Need.EMAIL -> c.emails.isNotEmpty()
        Need.ANY -> true
    }

    companion object {
        private const val TAG = "QL"

        fun digits(s: String): String = s.filter { it.isDigit() || it == '+' }

        /** Typed input that is clearly a phone number ("555 123 4567", "+1 (555) 123-4567"). */
        fun looksLikePhone(s: String): Boolean {
            val t = s.trim()
            if (t.isEmpty()) return false
            var digitCount = 0
            for (ch in t) {
                when {
                    ch.isDigit() -> digitCount++
                    ch in "+-() ." -> {}
                    else -> return false
                }
            }
            return digitCount >= 3
        }

        fun looksLikeEmail(s: String): Boolean {
            val t = s.trim()
            val at = t.indexOf('@')
            return at > 0 && t.indexOf('.', at) > at + 1 && !t.endsWith(".") && t.none { it.isWhitespace() }
        }
    }
}
