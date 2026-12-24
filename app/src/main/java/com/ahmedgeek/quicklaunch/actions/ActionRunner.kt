package com.ahmedgeek.quicklaunch.actions

import android.Manifest
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.telephony.SmsManager
import android.util.Log
import android.widget.Toast
import com.ahmedgeek.quicklaunch.R
import com.ahmedgeek.quicklaunch.settings.Prefs
import java.time.LocalDate
import java.time.ZoneId

/**
 * Turns a finished action into the intent that does it. Everything here opens another app's own UI
 * (with fields filled in) unless the user opted into direct SMS; nothing is sent behind their back.
 */
class ActionRunner(context: Context, private val prefs: Prefs) {
    private val app = context.applicationContext
    private val pm: PackageManager = app.packageManager

    fun has(permission: String): Boolean = app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    // ---- Communication -----------------------------------------------------------------------

    /**
     * Text [number]. Default: Google Messages (or the default SMS app) opens on that conversation with
     * [body] typed in, one tap from sent. With "send instantly" on and SMS permission granted, it is sent
     * as an SMS right away and still shows up in Messages.
     */
    fun message(number: String, body: String): Boolean {
        if (prefs.smsDirect && body.isNotBlank() && has(Manifest.permission.SEND_SMS)) {
            try {
                val sms = app.getSystemService(SmsManager::class.java) ?: SmsManager.getDefault()
                val parts = sms.divideMessage(body)
                if (parts.size > 1) sms.sendMultipartTextMessage(number, null, parts, null, null)
                else sms.sendTextMessage(number, null, body, null, null)
                toast(app.getString(R.string.action_sms_sent))
                return true
            } catch (e: RuntimeException) {
                Log.w(TAG, "direct SMS failed, opening Messages instead", e)
            }
        }
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number)))
            .putExtra("sms_body", body)
        val messagesApp = if (installed(GOOGLE_MESSAGES)) GOOGLE_MESSAGES else android.provider.Telephony.Sms.getDefaultSmsPackage(app)
        if (messagesApp == GOOGLE_MESSAGES) intent.setPackage(GOOGLE_MESSAGES)
        val ok = start(intent) || start(intent.setPackage(null))
        // Optional: press Send in Messages once this exact text is in its box.
        if (ok && prefs.autoSendMessages && body.isNotBlank() && messagesApp != null) {
            com.ahmedgeek.quicklaunch.shortcut.AutoSendService.armIfOn(messagesApp, body)
        }
        return ok
    }

    fun call(number: String): Boolean {
        val uri = Uri.parse("tel:" + Uri.encode(number))
        if (has(Manifest.permission.CALL_PHONE) && start(Intent(Intent.ACTION_CALL, uri))) return true
        return start(Intent(Intent.ACTION_DIAL, uri))
    }

    /** Opens a drafted email in the default mail app (Gmail opens it as a draft you can send). */
    fun email(to: String, subject: String, body: String): Boolean {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
            .putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, body)
        return start(intent)
    }

    fun openContact(c: Contact): Boolean {
        val uri = ContactsContract.Contacts.getLookupUri(c.id, c.lookupKey)
        return start(Intent(Intent.ACTION_VIEW, uri))
    }

    // ---- Time ----------------------------------------------------------------------------------

    /** Opens the calendar's new-event screen with title and time filled in. */
    fun event(e: TimeParser.Event): Boolean {
        val intent = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
        if (e.title.isNotBlank()) intent.putExtra(CalendarContract.Events.TITLE, e.title)
        val zone = ZoneId.systemDefault()
        val start = e.start(LocalDate.now())
        if (start != null) {
            val begin = start.atZone(zone).toInstant().toEpochMilli()
            intent.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            if (e.allDay) {
                intent.putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
                intent.putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start.plusDays(1).atZone(zone).toInstant().toEpochMilli())
            } else {
                val minutes = (e.durationMinutes ?: 60).toLong()
                intent.putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start.plusMinutes(minutes).atZone(zone).toInstant().toEpochMilli())
            }
        }
        return start(intent)
    }

    fun timer(seconds: Int, label: String?): Boolean {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (!label.isNullOrBlank()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        val ok = start(intent)
        if (ok) toast(app.getString(R.string.action_timer_started, TimeParser.formatDuration(seconds)))
        return ok
    }

    fun alarm(a: TimeParser.Alarm): Boolean {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, a.time.hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, a.time.minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (a.label.isNotBlank()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, a.label)
        val ok = start(intent)
        if (ok) toast(app.getString(R.string.action_alarm_set, formatTime(a.time)))
        return ok
    }

    // ---- Places, notes, app searches -----------------------------------------------------------

    fun navigate(place: String): Boolean {
        val nav = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(place)))
        if (installed(MAPS)) nav.setPackage(MAPS)
        return start(nav) || start(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place))))
    }

    /** Google Keep, then Samsung Notes, then whatever takes shared text. */
    fun note(text: String): Boolean {
        for (pkg in NOTE_APPS) {
            if (!installed(pkg)) continue
            val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).setPackage(pkg)
            if (start(i)) return true
        }
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        return start(Intent.createChooser(share, null))
    }

    fun appSearch(s: AppSearch, query: String): Boolean {
        if (s.template != null) {
            val uri = Uri.parse(s.template.replace("%s", Uri.encode(query)))
            if (start(Intent(Intent.ACTION_VIEW, uri).setPackage(s.packageName))) return true
            if (start(Intent(Intent.ACTION_VIEW, uri))) return true
        }
        val search = Intent(Intent.ACTION_SEARCH).setPackage(s.packageName).putExtra(SearchManager.QUERY, query)
        return start(search)
    }

    private val searchable = HashMap<String, Boolean>()

    /** Whether the app has its own exported search screen (ACTION_SEARCH). Cached; main thread. */
    fun hasSearchActivity(pkg: String): Boolean = searchable.getOrPut(pkg) {
        try {
            pm.queryIntentActivities(Intent(Intent.ACTION_SEARCH).setPackage(pkg), 0).any { it.activityInfo?.exported == true }
        } catch (e: RuntimeException) {
            false
        }
    }

    fun forgetPackage(pkg: String) {
        searchable.remove(pkg)
        lensLooked = false
    }

    private var lensLooked = false
    private var lensActivity: android.content.ComponentName? = null

    /** Google Lens's "share a picture to me" screen, inside the Google app. */
    fun lens(): android.content.ComponentName? {
        if (!lensLooked) {
            lensLooked = true
            lensActivity = try {
                pm.queryIntentActivities(Intent(Intent.ACTION_SEND).setType("image/jpeg").setPackage(GOOGLE_APP), 0)
                    .mapNotNull { it.activityInfo }
                    .firstOrNull { it.exported && it.name.contains("lens", ignoreCase = true) }
                    ?.let { android.content.ComponentName(it.packageName, it.name) }
            } catch (e: RuntimeException) {
                null
            }
        }
        return lensActivity
    }

    /** Hand a picture to one particular activity. */
    fun sharePicture(uri: Uri, to: android.content.ComponentName): Boolean {
        val i = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri).setComponent(to)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri(null, uri)
        return start(i)
    }

    /** The system asks before anything is removed. */
    fun uninstall(pkg: String): Boolean = start(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))

    fun openSetting(e: SettingsCatalog.Entry): Boolean {
        val i = Intent(e.action)
        if (e.action == android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION ||
            e.action == "android.settings.APPLICATION_DETAILS_SETTINGS"
        ) {
            i.data = Uri.parse("package:" + app.packageName)
        }
        return start(i) || start(Intent(android.provider.Settings.ACTION_SETTINGS))
    }

    fun copy(text: String) {
        val cm = app.getSystemService(ClipboardManager::class.java) ?: return
        try {
            cm.setPrimaryClip(ClipData.newPlainText("Quick Launch", text))
            // Newer versions show their own confirmation.
            if (android.os.Build.VERSION.SDK_INT < 33) toast("Copied")
        } catch (e: RuntimeException) {
            Log.w(TAG, "clipboard write failed", e)
        }
    }

    // ---- Plumbing ------------------------------------------------------------------------------

    fun installed(pkg: String): Boolean = try {
        pm.getLaunchIntentForPackage(pkg) != null
    } catch (e: RuntimeException) {
        false
    }

    fun start(intent: Intent): Boolean = try {
        app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "start refused: ${intent.action}", e)
        false
    } catch (e: RuntimeException) {
        Log.w(TAG, "start failed: ${intent.action}", e)
        false
    }

    private fun toast(msg: String) = Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()

    fun said(message: String) = toast(message)

    fun formatTime(t: java.time.LocalTime): String {
        val is24 = android.text.format.DateFormat.is24HourFormat(app)
        val f = java.time.format.DateTimeFormatter.ofPattern(if (is24) "H:mm" else "h:mm a")
        return t.format(f)
    }

    companion object {
        private const val TAG = "QL"
        const val GOOGLE_MESSAGES = "com.google.android.apps.messaging"
        const val MAPS = "com.google.android.apps.maps"
        const val GOOGLE_APP = "com.google.android.googlequicksearchbox"
        val NOTE_APPS = listOf("com.google.android.keep", "com.samsung.android.app.notes")
    }
}
