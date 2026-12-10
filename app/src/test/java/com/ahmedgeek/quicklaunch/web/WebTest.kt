package com.ahmedgeek.quicklaunch.web

import com.ahmedgeek.quicklaunch.search.Match
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebTest {
    @Test
    fun parsesGoogleChromeClient() {
        val body = """["app",["http://www.apple.com/","apple","apple store"],["Apple","",""],[],""" +
            """{"google:suggesttype":["NAVIGATION","QUERY","QUERY"],"google:verbatimrelevance":851}]"""
        val s = SuggestParser.parse(body)
        assertEquals(3, s.size)
        assertTrue(s[0].navigation)
        assertEquals("Apple", s[0].description)
        assertFalse(s[1].navigation)
        assertEquals("apple store", s[2].text)
    }

    @Test
    fun skipsCalculatorAnswers() {
        val body = """["12*7",["= 84","12*75"],["",""],[],{"google:suggesttype":["CALCULATOR","QUERY"]}]"""
        assertEquals(listOf("12*75"), SuggestParser.parse(body).map { it.text })
    }

    @Test
    fun parsesPlainOpenSearchAndJunk() {
        val s = SuggestParser.parse("""["you",["youtube","you tube music é"]]""")
        assertEquals(listOf("youtube", "you tube music é"), s.map { it.text })
        assertTrue(SuggestParser.parse("<html>nope</html>").isEmpty())
        assertTrue(SuggestParser.parse(")]}'\n[\"x\",[]]").isEmpty())
        assertTrue(SuggestParser.parse("[\"x\", [\"unterminated").isEmpty())
    }

    @Test
    fun sitesHelpers() {
        assertEquals("youtube.com", Sites.host("https://www.youtube.com/watch?v=1"))
        assertEquals("youtube.com/watch?v=1", Sites.display("https://www.youtube.com/watch?v=1"))
        assertEquals("youtube.com", Sites.known("youtube"))
        assertTrue(Sites.belongsTo("youtube.com", "youtube"))
        assertTrue(Sites.belongsTo("music.youtube.com", "youtube music"))
        assertFalse(Sites.belongsTo("apple.com", "youtube"))
        assertFalse(Sites.belongsTo("chromecast.com", "chrome"))
        assertNull(Sites.known("my weird app"))
        assertEquals("youtube.com", Sites.knownByPrefix("yout", 2).first().second)
    }

    @Test
    fun engineUrls() {
        assertEquals("https://www.google.com/search?q=a+b%26c", SearchEngine.GOOGLE.searchUrl("a b&c"))
        assertEquals(SearchEngine.DUCKDUCKGO, SearchEngine.byId("ddg"))
        assertEquals(SearchEngine.GOOGLE, SearchEngine.byId(null))
    }

    @Test
    fun genericMatch() {
        val t = Match.Target("Send message")
        assertTrue(Match.score(t, "send message") > Match.score(t, "send"))
        assertTrue(Match.score(t, "mess") >= Match.WORD_PREFIX - 200)
        assertTrue(Match.score(t, "sm") >= Match.INITIALS - 200)
        assertEquals(Match.NONE, Match.score(t, "xyz"))
    }
}
