package com.ahmedgeek.quicklaunch.search

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TypoTest {
    @Test
    fun forgivesOneSlip() {
        assertTrue(Typo.matches("calendar", "calender")) // wrong letter
        assertTrue(Typo.matches("spotify", "spotfy")) // missing
        assertTrue(Typo.matches("youtube", "youttube")) // doubled
        assertTrue(Typo.matches("youtube", "yuotube")) // swapped
        assertTrue(Typo.matches("instagram", "insta")) // simply the beginning
        assertTrue(Typo.matches("instagram", "intsa")) // the beginning, swapped
        assertTrue(Typo.matches("messages", "mesages"))
    }

    @Test
    fun butNotTwo() {
        assertFalse(Typo.matches("calendar", "kalender"))
        assertFalse(Typo.matches("spotify", "sptfy"))
        assertFalse(Typo.matches("camera", "carmel"))
        assertFalse(Typo.matches("maps", "mad"))
        assertFalse(Typo.matches("claude", "cla")) // too short to judge
        assertFalse(Typo.matches("settings", "getting"))
    }

    @Test fun wholeNames() {
        assertTrue(Typo.isWhole("calendar", "calender"))
        assertTrue(Typo.isWhole("spotify", "spotfy"))
        assertTrue(Typo.isWhole("google calendar", "google calender"))
        assertFalse(Typo.isWhole("calendar", "calen")) // the start of it, not all of it
        assertFalse(Typo.isWhole("work", "word")) // too short to tell
        assertFalse(Typo.isWhole("calculator", "calender"))
    }
}
