package com.ahmedgeek.quicklaunch.actions

/** What a typed command asks for. */
enum class Verb { MESSAGE, CALL, EMAIL, EVENT, TIMER, ALARM, NOTE, NAVIGATE, ASK, SEARCH }

/**
 * "text mom running late" -> (MESSAGE, "mom running late"). The verb phrase must be complete and
 * followed by a space or the end of the input; partial verbs ("mes") are handled by the action
 * catalog's ordinary matching instead. Pure Kotlin.
 */
object CommandParser {
    class Command(val verb: Verb, val rest: String)

    private val PHRASES: List<Pair<String, Verb>> = listOf(
        "send a message to" to Verb.MESSAGE, "send message to" to Verb.MESSAGE, "send a text to" to Verb.MESSAGE,
        "send a message" to Verb.MESSAGE, "send message" to Verb.MESSAGE, "send a text" to Verb.MESSAGE,
        "send text" to Verb.MESSAGE, "message" to Verb.MESSAGE, "msg" to Verb.MESSAGE, "text" to Verb.MESSAGE,
        "sms" to Verb.MESSAGE,
        "call" to Verb.CALL, "dial" to Verb.CALL, "phone" to Verb.CALL, "ring" to Verb.CALL,
        "send an email to" to Verb.EMAIL, "send email to" to Verb.EMAIL, "send an email" to Verb.EMAIL,
        "send email" to Verb.EMAIL, "compose email" to Verb.EMAIL, "draft email" to Verb.EMAIL,
        "draft an email" to Verb.EMAIL, "write email" to Verb.EMAIL, "email" to Verb.EMAIL, "mail" to Verb.EMAIL,
        "create an event" to Verb.EVENT, "create event" to Verb.EVENT, "new event" to Verb.EVENT,
        "add event" to Verb.EVENT, "add an event" to Verb.EVENT, "schedule" to Verb.EVENT, "event" to Verb.EVENT,
        "meeting" to Verb.EVENT,
        "set a timer for" to Verb.TIMER, "set timer for" to Verb.TIMER, "set a timer" to Verb.TIMER,
        "set timer" to Verb.TIMER, "start a timer" to Verb.TIMER, "start timer" to Verb.TIMER, "timer for" to Verb.TIMER,
        "timer" to Verb.TIMER,
        "set an alarm for" to Verb.ALARM, "set alarm for" to Verb.ALARM, "set an alarm" to Verb.ALARM,
        "set alarm" to Verb.ALARM, "wake me up at" to Verb.ALARM, "wake me at" to Verb.ALARM, "wake me up" to Verb.ALARM,
        "alarm for" to Verb.ALARM, "alarm at" to Verb.ALARM, "alarm" to Verb.ALARM,
        "take a note" to Verb.NOTE, "take note" to Verb.NOTE, "new note" to Verb.NOTE, "create note" to Verb.NOTE,
        "note" to Verb.NOTE,
        "navigate to" to Verb.NAVIGATE, "directions to" to Verb.NAVIGATE, "drive to" to Verb.NAVIGATE,
        "take me to" to Verb.NAVIGATE, "navigate" to Verb.NAVIGATE, "directions" to Verb.NAVIGATE,
        "ask" to Verb.ASK,
        "search for" to Verb.SEARCH, "search the web for" to Verb.SEARCH, "google" to Verb.SEARCH, "search" to Verb.SEARCH,
    ).sortedByDescending { it.first.length }

    /** Leading words after the verb that only connect it to its argument ("message to mom"). */
    private val LEAD_FILLERS = mapOf(
        Verb.MESSAGE to listOf("to "), Verb.EMAIL to listOf("to "), Verb.TIMER to listOf("for "),
        Verb.ALARM to listOf("for ", "at "), Verb.NAVIGATE to listOf("to "), Verb.CALL to listOf("to "),
    )

    fun parse(raw: String): Command? {
        val s = raw.trimStart()
        val lower = s.lowercase()
        for ((phrase, verb) in PHRASES) {
            if (!lower.startsWith(phrase)) continue
            if (lower.length > phrase.length && !lower[phrase.length].isWhitespace()) continue
            var rest = s.substring(phrase.length).trimStart()
            for (f in LEAD_FILLERS[verb].orEmpty()) {
                if (rest.lowercase().startsWith(f)) rest = rest.substring(f.length).trimStart()
            }
            return Command(verb, rest)
        }
        return null
    }

    /**
     * Splits [raw] after its first [words] whitespace-separated words, keeping the rest verbatim:
     * splitWords("claude   tell me", 1) -> ("claude", "tell me"). Null when there are fewer words.
     */
    fun splitWords(raw: String, words: Int): Pair<String, String>? {
        var i = 0
        val s = raw.trimStart()
        var count = 0
        while (count < words) {
            while (i < s.length && s[i].isWhitespace()) i++
            if (i >= s.length) return null
            while (i < s.length && !s[i].isWhitespace()) i++
            count++
        }
        return s.substring(0, i) to s.substring(i).trim()
    }
}
