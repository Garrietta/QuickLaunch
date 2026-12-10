package com.ahmedgeek.quicklaunch.actions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class ParsersTest {
    // Thursday, Dec 10 2026, 13:50
    private val now = LocalDateTime.of(2026, 12, 10, 13, 50)

    @Test
    fun calcEvaluatesArithmetic() {
        assertEquals("84", Calc.evaluate("12*7"))
        assertEquals("49", Calc.evaluate("(3+4)^2"))
        assertEquals("30", Calc.evaluate("200 * 15%"))
        assertEquals("312.5", Calc.evaluate("1,250 / 4"))
        assertEquals("6", Calc.evaluate("2x3"))
        assertEquals("0.333333333333", Calc.evaluate("1/3"))
    }

    @Test
    fun calcIgnoresNonMath() {
        assertNull(Calc.evaluate("youtube"))
        assertNull(Calc.evaluate("2024"))
        assertNull(Calc.evaluate("-5"))
        assertNull(Calc.evaluate("1/0"))
        assertNull(Calc.evaluate("fix 2+2"))
        assertNull(Calc.evaluate("3+"))
    }

    @Test
    fun eventWithDateTimeAndDuration() {
        val e = TimeParser.parseEvent("lunch with Sam tomorrow at 1pm for 90 min", now)
        assertEquals("Lunch with Sam", e.title)
        assertEquals(LocalDate.of(2026, 12, 11), e.date)
        assertEquals(LocalTime.of(13, 0), e.time)
        assertEquals(90, e.durationMinutes)
    }

    @Test
    fun eventWeekdayMonthAndBareHour() {
        val fri = TimeParser.parseEvent("dentist friday at 3", now)
        assertEquals("Dentist", fri.title)
        assertEquals(LocalDate.of(2026, 12, 11), fri.date)
        assertEquals(LocalTime.of(15, 0), fri.time)

        val dec = TimeParser.parseEvent("Mom's birthday dec 24", now)
        assertEquals("Mom's birthday", dec.title)
        assertEquals(LocalDate.of(2026, 12, 24), dec.date)
        assertTrue(dec.allDay)

        val jan = TimeParser.parseEvent("Party January 3rd 8:30pm", now)
        assertEquals(LocalDate.of(2027, 1, 3), jan.date)
        assertEquals(LocalTime.of(20, 30), jan.time)
        assertEquals("Party", jan.title)

        val nextThu = TimeParser.parseEvent("standup next thursday 9:15am", now)
        assertEquals(LocalDate.of(2026, 12, 17), nextThu.date)
        assertEquals(LocalTime.of(9, 15), nextThu.time)
    }

    @Test
    fun eventKeepsNumbersThatAreNotTimes() {
        val e = TimeParser.parseEvent("buy 3 tickets", now)
        assertEquals("Buy 3 tickets", e.title)
        assertNull(e.time)
        assertNull(e.date)
    }

    @Test
    fun alarms() {
        assertEquals(LocalTime.of(7, 0), TimeParser.parseAlarm("7")!!.time)
        assertEquals(LocalTime.of(18, 45), TimeParser.parseAlarm("6:45 pm")!!.time)
        assertEquals(LocalTime.of(19, 30), TimeParser.parseAlarm("19:30")!!.time)
        val labeled = TimeParser.parseAlarm("6am gym")!!
        assertEquals(LocalTime.of(6, 0), labeled.time)
        assertEquals("Gym", labeled.label)
        assertNull(TimeParser.parseAlarm("soon"))
    }

    @Test
    fun durations() {
        assertEquals(300, TimeParser.parseDuration("5"))
        assertEquals(300, TimeParser.parseDuration("5 min"))
        assertEquals(5400, TimeParser.parseDuration("1h30m"))
        assertEquals(5400, TimeParser.parseDuration("1 hour 30 minutes"))
        assertEquals(90, TimeParser.parseDuration("90s"))
        assertEquals(90, TimeParser.parseDuration("1:30"))
        assertEquals(1800, TimeParser.parseDuration("half an hour"))
        assertEquals(3600, TimeParser.parseDuration("an hour"))
        assertNull(TimeParser.parseDuration("pasta"))
        assertEquals("1 hr 30 min", TimeParser.formatDuration(5400))
    }

    @Test
    fun commands() {
        val text = CommandParser.parse("text mom running late")!!
        assertEquals(Verb.MESSAGE, text.verb)
        assertEquals("mom running late", text.rest)
        assertEquals("mom", CommandParser.parse("send a message to mom")!!.rest)
        assertEquals(Verb.TIMER, CommandParser.parse("set a timer for 10 min")!!.verb)
        assertEquals("10 min", CommandParser.parse("set a timer for 10 min")!!.rest)
        assertEquals(Verb.ALARM, CommandParser.parse("wake me up at 7")!!.verb)
        assertEquals("", CommandParser.parse("call")!!.rest)
        assertNull(CommandParser.parse("callbreak"))
        assertNull(CommandParser.parse("textnow"))
        assertEquals(Verb.NAVIGATE, CommandParser.parse("directions to costco")!!.verb)
        assertEquals("costco", CommandParser.parse("directions to costco")!!.rest)
    }

    @Test
    fun splitWords() {
        assertEquals("claude" to "tell me a joke", CommandParser.splitWords("claude   tell me a joke", 1))
        assertEquals("claude code" to "fix it", CommandParser.splitWords("claude code fix it", 2))
        assertNull(CommandParser.splitWords("claude", 2))
        assertNotNull(CommandParser.splitWords("claude", 1))
        assertFalse(CommandParser.splitWords("claude", 1)!!.second.isNotEmpty())
    }
}
