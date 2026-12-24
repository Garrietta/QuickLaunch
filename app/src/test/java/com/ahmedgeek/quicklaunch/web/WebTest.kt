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
        val s = SuggestParser.parse(body).items
        assertEquals(3, s.size)
        assertTrue(s[0].navigation)
        assertEquals("Apple", s[0].description)
        assertFalse(s[1].navigation)
        assertEquals("apple store", s[2].text)
    }

    @Test
    fun separatesCalculatorAnswers() {
        // As Google sent it on Dec 23 2026.
        val body = ")]}'\n" + """["5 miles in km",["= 8.04672 kilometers","5 miles in km running time"],["Calculator",""],[],""" +
            """{"google:verbatimrelevance":1300,"google:suggesttype":["CALCULATOR","QUERY"],"google:suggestsubtypes":[null,[512,948]]}]"""
        val r = SuggestParser.parse(body)
        assertEquals("8.04672 kilometers", r.answer)
        assertEquals(listOf("5 miles in km running time"), r.items.map { it.text })
    }

    @Test
    fun richSuggestionsHaveNamesAndPictures() {
        // As Google sent it on Dec 23 2026, shortened.
        val body = ")]}'\n" + """[[["taylor swift",46,[512,433],{"zs":"https://encrypted-tbn0.gstatic.com/images?q\u003dtbn:x","zi":"American singer-songwriter","lm":[],"zh":"Taylor Swift"}],""" +
            """["taylor swift\u003cb\u003e net worth\u003c/b\u003e",0,[512]],["taylor swift\u003cb\u003e \u0026amp; travis\u003c/b\u003e",0,[512]]],{"q":"x"}]"""
        val s = SuggestParser.parseRich(body).items
        assertEquals(listOf("taylor swift", "taylor swift net worth", "taylor swift & travis"), s.map { it.text })
        assertEquals("Taylor Swift", s[0].title)
        assertEquals("American singer-songwriter", s[0].description)
        assertTrue(s[0].image!!.startsWith("https://encrypted-tbn0"))
        assertNull(s[1].image)
    }

    @Test
    fun mergingKeepsWebsitesAndAnswers() {
        val rich = Suggestions(listOf(Suggestion("youtube", description = "Video sharing company"), Suggestion("youtube music")))
        val basic = Suggestions(listOf(Suggestion("youtube tv"), Suggestion("https://www.youtube.com/", true, "YouTube")), "42")
        val m = SuggestParser.merge(rich, basic)
        assertEquals(listOf("youtube", "youtube music", "https://www.youtube.com/"), m.items.map { it.text })
        assertEquals("42", m.answer)
        assertEquals(2, SuggestParser.merge(null, basic).items.size)
        assertEquals(2, SuggestParser.merge(rich, null).items.size)
        assertTrue(SuggestParser.merge(null, null).items.isEmpty())
    }

    @Test
    fun trendsFeed() {
        val xml = """<rss><channel><title>Daily Search Trends</title><item><title>cavaliers vs wizards</title><ht:approx_traffic>20000+</ht:approx_traffic>
            <ht:news_item><ht:news_item_title>Cavs &amp; more</ht:news_item_title></ht:news_item></item><item><title>rock &amp; roll</title></item></channel></rss>"""
        val t = TrendsParser.parse(xml)
        assertEquals(listOf("cavaliers vs wizards", "rock & roll"), t.map { it.query })
        assertEquals("20000+", t[0].traffic)
        assertNull(t[1].traffic)
        assertTrue(TrendsParser.parse("<html>").isEmpty())
    }

    @Test
    fun parsesPlainOpenSearchAndJunk() {
        val s = SuggestParser.parse("""["you",["youtube","you tube music é"]]""").items
        assertEquals(listOf("youtube", "you tube music é"), s.map { it.text })
        assertTrue(SuggestParser.parse("<html>nope</html>").items.isEmpty())
        assertTrue(SuggestParser.parse(")]}'\n[\"x\",[]]").items.isEmpty())
        assertTrue(SuggestParser.parse("[\"x\", [\"unterminated").items.isEmpty())
    }

    @Test
    fun sitesHelpers() {
        assertEquals("youtube.com", Sites.host("https://www.youtube.com/watch?v=1"))
        assertEquals("youtube.com/watch?v=1", Sites.display("https://www.youtube.com/watch?v=1"))
        assertEquals("wikipedia", Sites.name("https://en.wikipedia.org/wiki/Fold"))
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
        assertEquals(
            "https://www.google.com/complete/search?client=gws-wiz&xssi=t&hl=en&gl=US&q=a+b",
            SearchEngine.GOOGLE.richUrl("a b", java.util.Locale.US),
        )
        assertNull(SearchEngine.BING.richUrl("a"))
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
