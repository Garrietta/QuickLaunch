package com.ahmedgeek.quicklaunch.actions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class AnswersTest {
    private fun units(q: String) = Units.convert(q)?.result

    @Test
    fun convertsUnits() {
        assertEquals("8.05 km", units("5 miles in km"))
        assertEquals("8.05 km", units("5mi to km"))
        assertEquals("8.05 km", units("convert 5 miles to kilometers"))
        assertEquals("22.2°C", units("72f"))
        assertEquals("22.2°C", units("72 fahrenheit in celsius"))
        assertEquals("-40°F", units("-40 c to f"))
        assertEquals("709.8 ml", units("3 cups to ml"))
        assertEquals("1 mile", units("1.609344 km to miles"))
        assertEquals("180 cm", units("1.8 m in cm"))
        assertEquals("104.6 km/h", units("65 mph"))
        assertEquals("2,048,000 KB", units("2.048 gb in kb"))
        assertEquals("90 minutes", units("1.5 hours in minutes"))
    }

    @Test
    fun answersHowMany() {
        assertEquals("236.6 ml", units("how many ml in a cup"))
        assertEquals("10,560 feet", units("how many feet in 2 miles"))
        assertEquals("3 tsp", units("how many teaspoons are in a tablespoon?"))
    }

    @Test
    fun ouncesOfALiquid() {
        assertEquals("236.6 ml", units("8 oz in ml"))
        assertEquals("226.8 g", units("8 oz in grams"))
        assertEquals("226.8 g", units("8 oz"))
    }

    @Test
    fun leavesOrdinaryQueriesAlone() {
        for (q in listOf(
            "5 guys", "2024", "7 eleven", "3 body problem", "24 hours", "90 day fiance", "iphone 16 in pink", "miles", "5 miles in usd",
            "100 m sprint record", "5g", "3m",
        )) assertNull(q, units(q))
        assertEquals("3.28 feet", units("1 m"))
    }

    private fun money(q: String, home: String = "USD") = Currency.parse(q, home)?.let { "${it.amount} ${it.from} ${it.to}" }

    @Test
    fun readsCurrencyQuestions() {
        assertEquals("100.0 USD EUR", money("100 usd to eur"))
        assertEquals("50.0 USD GBP", money("$50 in pounds"))
        assertEquals("50.0 GBP USD", money("£50"))
        assertEquals("1000.0 JPY USD", money("1000 yen"))
        assertEquals("1000.0 JPY USD", money("1,000 yen in dollars"))
        assertEquals("20.0 GBP USD", money("20 pounds to dollars"))
        assertEquals("1.0 USD EUR", money("usd to eur"))
        assertEquals("2500.0 EUR USD", money("€2.5k"))
        assertEquals("15.0 CAD EUR", money("c$15", home = "EUR"))
    }

    @Test
    fun moneyIsNotEverything() {
        assertNull(money("20 pounds"))
        assertNull(money("20 pounds to kg"))
        assertNull(money("$50"))
        assertNull(money("50 dollars"))
        assertNull(money("50 cent"))
        assertNull(money("try to sleep"))
        assertNull(money("youtube to mp3"))
        assertNull(money("2024"))
    }

    @Test
    fun formatsMoney() {
        assertEquals("93.65 EUR", Currency.format(93.65, "EUR"))
        assertEquals("16,176 JPY", Currency.format(16176.4, "JPY"))
        assertEquals("0.0062 USD", Currency.format(0.00618, "USD"))
    }

    private val noon = Instant.parse("2026-12-23T17:00:00Z") // noon in New York
    private val here = ZoneId.of("America/New_York")
    private fun clock(q: String) = WorldClock.answer(q, noon, here)

    @Test
    fun tellsTheTimeElsewhere() {
        val tokyo = clock("time in tokyo")!!
        assertEquals("Tokyo", tokyo.place)
        assertEquals(2, tokyo.there.hour)
        assertEquals(1, tokyo.dayShift)
        assertEquals("14 hours ahead", WorldClock.offsetText(tokyo.offsetMinutes))
        assertEquals(17, clock("what time is it in london?")!!.there.hour)
        assertEquals(22, clock("india time")!!.there.hour)
        assertEquals("10 hr 30 min ahead", WorldClock.offsetText(clock("time in new delhi")!!.offsetMinutes))
        assertEquals("LA", clock("time in la")!!.place)
        assertEquals("3 hours behind", WorldClock.offsetText(clock("what's the time in san francisco right now")!!.offsetMinutes))
        assertEquals("Same time as here", WorldClock.offsetText(clock("nyc time")!!.offsetMinutes))
    }

    @Test
    fun timeIsNotAlwaysAPlace() {
        for (q in listOf("timer 5 min", "time", "prime time", "what time does target close", "time magazine", "once upon a time in hollywood", "big time")) assertNull(q, clock(q))
        assertNotNull(clock("paris time"))
    }
}
