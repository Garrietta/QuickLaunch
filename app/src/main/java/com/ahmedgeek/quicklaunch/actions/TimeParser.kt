package com.ahmedgeek.quicklaunch.actions

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.MonthDay
import java.time.temporal.TemporalAdjusters

/**
 * Natural-language times for the built-in actions, English only:
 * events ("lunch with Sam tomorrow at 1pm for 90 min"), alarms ("6:45am"), timers ("1h 30m").
 * Pure Kotlin (java.time is available from API 26), so it is unit-tested on the JVM.
 */
object TimeParser {

    class Event(
        val title: String,
        val date: LocalDate?,
        val time: LocalTime?,
        val durationMinutes: Int?,
    ) {
        val allDay: Boolean get() = date != null && time == null

        /** Start, defaulting the date to today when only a time was given. */
        fun start(today: LocalDate): LocalDateTime? = when {
            time != null -> LocalDateTime.of(date ?: today, time)
            date != null -> date.atStartOfDay()
            else -> null
        }
    }

    private class Tok(val raw: String, val w: String) {
        var used = false
    }

    private val WEEKDAYS = mapOf(
        "mon" to DayOfWeek.MONDAY, "monday" to DayOfWeek.MONDAY,
        "tue" to DayOfWeek.TUESDAY, "tues" to DayOfWeek.TUESDAY, "tuesday" to DayOfWeek.TUESDAY,
        "wed" to DayOfWeek.WEDNESDAY, "weds" to DayOfWeek.WEDNESDAY, "wednesday" to DayOfWeek.WEDNESDAY,
        "thu" to DayOfWeek.THURSDAY, "thur" to DayOfWeek.THURSDAY, "thurs" to DayOfWeek.THURSDAY, "thursday" to DayOfWeek.THURSDAY,
        "fri" to DayOfWeek.FRIDAY, "friday" to DayOfWeek.FRIDAY,
        "sat" to DayOfWeek.SATURDAY, "saturday" to DayOfWeek.SATURDAY,
        "sun" to DayOfWeek.SUNDAY, "sunday" to DayOfWeek.SUNDAY,
    )

    private val MONTHS = mapOf(
        "jan" to 1, "january" to 1, "feb" to 2, "february" to 2, "mar" to 3, "march" to 3,
        "apr" to 4, "april" to 4, "may" to 5, "jun" to 6, "june" to 6, "jul" to 7, "july" to 7,
        "aug" to 8, "august" to 8, "sep" to 9, "sept" to 9, "september" to 9, "oct" to 10, "october" to 10,
        "nov" to 11, "november" to 11, "dec" to 12, "december" to 12,
    )

    private val NUMBER_WORDS = mapOf(
        "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
        "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "fifteen" to 15, "twenty" to 20, "thirty" to 30,
        "forty" to 40, "forty-five" to 45, "sixty" to 60, "ninety" to 90,
    )

    private val CLOCK = Regex("""^(\d{1,2})(?::(\d{2}))?(am|pm|a|p)?$""")
    private val SLASH_DATE = Regex("""^(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?$""")
    private val ORDINAL = Regex("""^(\d{1,2})(st|nd|rd|th)?$""")

    // ---- Events ------------------------------------------------------------------------------

    fun parseEvent(text: String, now: LocalDateTime): Event {
        val toks = tokenize(text)
        val today = now.toLocalDate()
        var date: LocalDate? = null
        var time: LocalTime? = null
        var duration: Int? = null
        var defaultTime: LocalTime? = null

        var i = 0
        while (i < toks.size) {
            val t = toks[i]
            if (t.used) {
                i++
                continue
            }
            val w = t.w
            // "for 30 min", "for an hour", "for 2 hours"
            if (w == "for" && i + 1 < toks.size) {
                val (mins, n) = durationAt(toks, i + 1)
                if (mins != null) {
                    duration = mins
                    markUsed(toks, i, n + 1)
                    i += n + 1
                    continue
                }
            }
            // "in 3 days", "in 2 hours", "in 30 minutes"
            if (w == "in" && i + 2 < toks.size) {
                val n = number(toks[i + 1].w)
                val unit = toks[i + 2].w
                if (n != null) {
                    when {
                        unit.startsWith("day") -> { date = today.plusDays(n.toLong()); markUsed(toks, i, 3); i += 3; continue }
                        unit.startsWith("week") -> { date = today.plusWeeks(n.toLong()); markUsed(toks, i, 3); i += 3; continue }
                        unit.startsWith("hour") || unit == "hr" || unit == "hrs" -> {
                            val at = now.plusHours(n.toLong())
                            date = at.toLocalDate(); time = at.toLocalTime().withSecond(0).withNano(0)
                            markUsed(toks, i, 3); i += 3; continue
                        }
                        unit.startsWith("min") -> {
                            val at = now.plusMinutes(n.toLong())
                            date = at.toLocalDate(); time = at.toLocalTime().withSecond(0).withNano(0)
                            markUsed(toks, i, 3); i += 3; continue
                        }
                    }
                }
            }
            when (w) {
                "today" -> { date = today; t.used = true }
                "tonight" -> { date = today; defaultTime = LocalTime.of(19, 0); t.used = true }
                "tomorrow", "tmrw", "tmr", "tomorow" -> { date = today.plusDays(1); t.used = true }
                "noon", "midday" -> { time = LocalTime.NOON; t.used = true }
                "midnight" -> { time = LocalTime.MIDNIGHT; t.used = true }
                "morning" -> { if (time == null) defaultTime = LocalTime.of(9, 0); t.used = true }
                "afternoon" -> { if (time == null) defaultTime = LocalTime.of(14, 0); t.used = true }
                "evening" -> { if (time == null) defaultTime = LocalTime.of(18, 0); t.used = true }
            }
            if (t.used) {
                i++
                continue
            }
            // "day after tomorrow"
            if (w == "day" && i + 2 < toks.size && toks[i + 1].w == "after" && toks[i + 2].w.startsWith("tom")) {
                date = today.plusDays(2)
                markUsed(toks, i, 3)
                i += 3
                continue
            }
            // Weekdays, with optional "next" / "this" before them.
            WEEKDAYS[w]?.let { dow ->
                val next = i > 0 && toks[i - 1].w == "next" && !toks[i - 1].used
                var d = today.with(TemporalAdjusters.nextOrSame(dow))
                if (next) {
                    // "next friday" said on a Friday means a week from today; otherwise the coming one.
                    if (d == today) d = d.plusWeeks(1)
                    toks[i - 1].used = true
                }
                date = d
                t.used = true
            }
            if (t.used) {
                i++
                continue
            }
            // "dec 12", "december 12th", "12 dec"
            MONTHS[w]?.let { month ->
                val after = toks.getOrNull(i + 1)?.takeIf { !it.used }?.let { ORDINAL.matchEntire(it.w) }
                val before = toks.getOrNull(i - 1)?.takeIf { !it.used }?.let { ORDINAL.matchEntire(it.w) }
                val dayMatch = after ?: before
                if (dayMatch != null) {
                    val day = dayMatch.groupValues[1].toInt()
                    monthDay(month, day, today)?.let { d ->
                        date = d
                        t.used = true
                        (if (after != null) toks[i + 1] else toks[i - 1]).used = true
                    }
                }
            }
            if (t.used) {
                i++
                continue
            }
            SLASH_DATE.matchEntire(w)?.let { m ->
                val month = m.groupValues[1].toInt()
                val day = m.groupValues[2].toInt()
                val yearText = m.groupValues[3]
                val d = if (yearText.isNotEmpty()) {
                    val y = yearText.toInt().let { if (it < 100) 2000 + it else it }
                    runCatching { LocalDate.of(y, month, day) }.getOrNull()
                } else {
                    monthDay(month, day, today)
                }
                if (d != null) {
                    date = d
                    t.used = true
                }
            }
            if (t.used) {
                i++
                continue
            }
            // Times: "3pm", "3:30", "15:00", "at 3", "3 pm"
            val prevAt = i > 0 && (toks[i - 1].w == "at" || toks[i - 1].w == "@")
            val nextMeridiem = toks.getOrNull(i + 1)?.w?.takeIf { it == "am" || it == "pm" || it == "a.m." || it == "p.m." }
            val clock = clockAt(w, nextMeridiem, requireMarker = !prevAt)
            if (clock != null) {
                time = clock
                t.used = true
                if (prevAt) toks[i - 1].used = true
                if (nextMeridiem != null) toks[i + 1].used = true
                i++
                continue
            }
            i++
        }
        if (time == null) time = defaultTime
        // A time already past today with no date means the next occurrence? No: events usually mean today.
        val title = buildTitle(toks)
        return Event(title, date, time, duration)
    }

    private fun monthDay(month: Int, day: Int, today: LocalDate): LocalDate? {
        val md = runCatching { MonthDay.of(month, day) }.getOrNull() ?: return null
        var d = md.atYear(today.year)
        if (d.isBefore(today)) d = md.atYear(today.year + 1)
        return d
    }

    // ---- Alarms ------------------------------------------------------------------------------

    class Alarm(val time: LocalTime, val label: String)

    /** "7", "7am", "6:45 pm", "19:30", "noon", "at 6 wake up" -> time plus the leftover words as label. */
    fun parseAlarm(text: String): Alarm? {
        val toks = tokenize(text)
        var time: LocalTime? = null
        for (i in toks.indices) {
            val t = toks[i]
            if (t.used) continue
            when (t.w) {
                "noon", "midday" -> { time = LocalTime.NOON; t.used = true; break }
                "midnight" -> { time = LocalTime.MIDNIGHT; t.used = true; break }
            }
            val nextMeridiem = toks.getOrNull(i + 1)?.w?.takeIf { it == "am" || it == "pm" }
            val c = clockAt(t.w, nextMeridiem, requireMarker = false, alarm = true)
            if (c != null) {
                time = c
                t.used = true
                if (nextMeridiem != null) toks[i + 1].used = true
                if (i > 0 && (toks[i - 1].w == "at" || toks[i - 1].w == "for")) toks[i - 1].used = true
                break
            }
        }
        return time?.let { Alarm(it, buildTitle(toks)) }
    }

    // ---- Timers ------------------------------------------------------------------------------

    /** Seconds for "5", "5 min", "5m", "1h30m", "1 hour 30 minutes", "90s", "1:30", "half an hour". */
    fun parseDuration(text: String): Int? {
        val s = text.trim().lowercase().removePrefix("for ").trim()
        if (s.isEmpty()) return null
        if (s == "half an hour" || s == "half hour") return 30 * 60
        Regex("""^(\d{1,2}):(\d{2})(?::(\d{2}))?$""").matchEntire(s)?.let { m ->
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            val c = m.groupValues[3]
            return if (c.isEmpty()) a * 60 + b else a * 3600 + b * 60 + c.toInt()
        }
        s.toIntOrNull()?.let { return if (it in 1..999) it * 60 else null }
        // Split "1h30m" into "1 h 30 m", then read number-unit pairs.
        val spaced = s.replace(Regex("""(\d)([a-z])"""), "$1 $2").replace(Regex("""([a-z])(\d)"""), "$1 $2")
        val words = spaced.split(Regex("""[\s,]+""")).filter { it.isNotEmpty() && it != "and" }
        var total = 0
        var i = 0
        var any = false
        while (i < words.size) {
            val n = number(words[i]) ?: return null
            val unit = words.getOrNull(i + 1) ?: return null
            val secs = unitSeconds(unit) ?: return null
            total += n * secs
            any = true
            i += 2
        }
        return if (any && total in 1..(24 * 3600)) total else null
    }

    fun formatDuration(seconds: Int): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        val parts = ArrayList<String>(3)
        if (h > 0) parts.add("$h hr")
        if (m > 0) parts.add("$m min")
        if (s > 0) parts.add("$s sec")
        return parts.joinToString(" ")
    }

    // ---- Helpers -----------------------------------------------------------------------------

    private fun tokenize(text: String): List<Tok> =
        text.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }.map { raw ->
            Tok(raw, raw.lowercase().trimEnd(',', '.', ';', '!', '?').let { if (it.endsWith("p.m") || it.endsWith("a.m")) "$it." else it })
        }

    private fun markUsed(toks: List<Tok>, from: Int, count: Int) {
        for (k in from until minOf(toks.size, from + count)) toks[k].used = true
    }

    private fun number(w: String): Int? = w.toIntOrNull() ?: NUMBER_WORDS[w]

    private fun unitSeconds(u: String): Int? = when {
        u == "h" || u == "hr" || u == "hrs" || u.startsWith("hour") -> 3600
        u == "m" || u == "min" || u == "mins" || u.startsWith("minute") -> 60
        u == "s" || u == "sec" || u == "secs" || u.startsWith("second") -> 1
        else -> null
    }

    /** "30 min" / "an hour" / "2 hours" / "90 minutes" / "1.5 hours" at [at]; returns minutes and tokens used. */
    private fun durationAt(toks: List<Tok>, at: Int): Pair<Int?, Int> {
        val first = toks.getOrNull(at)?.w ?: return null to 0
        val unitTok = toks.getOrNull(at + 1)?.w
        val n = first.toDoubleOrNull() ?: NUMBER_WORDS[first]?.toDouble()
        if (n != null && unitTok != null) {
            val secs = unitSeconds(unitTok) ?: return null to 0
            return (n * secs / 60).toInt().takeIf { it > 0 } to 2
        }
        // "for 30m", "for 2h"
        Regex("""^(\d+)(h|m|hr|hrs|min|mins)$""").matchEntire(first)?.let { m ->
            val secs = unitSeconds(m.groupValues[2]) ?: return null to 0
            return (m.groupValues[1].toInt() * secs / 60) to 1
        }
        return null to 0
    }

    /**
     * Clock time from one token (plus a separate "am"/"pm" token). Without an explicit marker
     * (am/pm, colon, or "at" before it) a bare number is not a time, so "3 tickets" stays text.
     * Bare hours guess the sensible half: 1-6 -> pm for events, 7-11 -> am; alarms always am.
     */
    private fun clockAt(w: String, meridiemToken: String?, requireMarker: Boolean, alarm: Boolean = false): LocalTime? {
        val m = CLOCK.matchEntire(w) ?: return null
        var hour = m.groupValues[1].toInt()
        val minuteText = m.groupValues[2]
        val minute = if (minuteText.isEmpty()) 0 else minuteText.toInt()
        val mer = m.groupValues[3].ifEmpty { meridiemToken?.replace(".", "") ?: "" }
        if (minute > 59) return null
        if (requireMarker && mer.isEmpty() && minuteText.isEmpty()) return null
        when {
            mer.startsWith("p") -> {
                if (hour !in 1..12) return null
                if (hour != 12) hour += 12
            }
            mer.startsWith("a") -> {
                if (hour !in 1..12) return null
                if (hour == 12) hour = 0
            }
            else -> {
                if (hour > 23) return null
                if (!alarm && minuteText.isEmpty() && hour in 1..6) hour += 12
                if (!alarm && minuteText.isNotEmpty() && hour in 1..6) hour += 12
            }
        }
        return LocalTime.of(hour, minute)
    }

    private val FILLER_EDGES = setOf("at", "on", "for", "from", "in", "the", "to", "by", "@", "-", "next", "this")

    private fun buildTitle(toks: List<Tok>): String {
        val words = toks.filter { !it.used }.map { it.raw.trimEnd(',', ';') }.toMutableList()
        while (words.isNotEmpty() && words.last().lowercase() in FILLER_EDGES) words.removeAt(words.size - 1)
        while (words.isNotEmpty() && words.first().lowercase() in FILLER_EDGES) words.removeAt(0)
        val title = words.joinToString(" ")
        return title.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }
}
