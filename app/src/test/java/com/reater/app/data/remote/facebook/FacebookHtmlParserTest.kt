package com.reater.app.data.remote.facebook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FacebookHtmlParserTest {

    @Test
    fun parsesReelWithMultilineHexEntitiesVideoAndAuthor() {
        val html = """
            <html>
            <head>
            <title>&#x8ddf;&#x8457;&#x53f0;&#x5927; MeDA Lab &#x7814;&#x7a76;&#x5718;&#x968a; &#x1fa7a;
            &#x5bd2;&#x5047;&#x5831;&#x540d;&#x4e2d;&#xff01;
            #AI #&#x91ab;&#x7642; | AI 4 kids | Facebook</title>
            <meta property="og:title" content="1.4&#xa0;&#x842c;&#x6b21;&#x89c0;&#x770b; &#xb7; 21 &#x500b;&#x5fc3;&#x60c5; | &#x8ddf;&#x8457;&#x53f0;&#x5927;..." />
            <meta property="og:description" content="&#x8ddf;&#x8457;&#x53f0;&#x5927;..." />
            <meta property="og:url" content="https://www.facebook.com/reel/1443184767973865/" />
            <meta property="og:image" content="https://scontent-tpe1-1.xx.fbcdn.net/v/thumb.jpg?a=1&amp;b=2" />
            <meta property="og:video" content="https://video-tpe5-1.xx.fbcdn.net/o1/v/reel.mp4?_nc_cat=111&amp;_nc_sid=8bf8fe" />
            </head>
            </html>
        """.trimIndent()

        val parsed = FacebookHtmlParser.parse(html, "https://www.facebook.com/share/r/1DwMXn1WPM/")
        assertNotNull(parsed)
        assertEquals("AI 4 kids", parsed!!.author)
        assertTrue(parsed.bodyText.contains("跟著台大 MeDA Lab 研究團隊 🩺"))
        assertTrue(parsed.bodyText.contains("寒假報名中！"))
        assertEquals("https://www.facebook.com/reel/1443184767973865/", parsed.resolvedUrl)
        assertEquals(1, parsed.media.size)
        assertEquals("VIDEO", parsed.media[0].kind)
        assertEquals(
            "https://video-tpe5-1.xx.fbcdn.net/o1/v/reel.mp4?_nc_cat=111&_nc_sid=8bf8fe",
            parsed.media[0].remoteUrl
        )
    }

    @Test
    fun parsesPostImageAndSkipsLookasideCrawlerUrl() {
        val htmlWithRealImage = """
            <html><head>
            <title>短標題 | Facebook</title>
            <meta content="It's a longer post body
            with second line and &#064;mention" property="og:description" />
            <meta property="og:image" content="https://scontent-tpe5-1.xx.fbcdn.net/v/photo.jpg?x=1&amp;y=2" />
            </head></html>
        """.trimIndent()

        val parsed = FacebookHtmlParser.parse(htmlWithRealImage, "https://www.facebook.com/share/p/abc/")!!
        assertEquals("It's a longer post body\nwith second line and @mention", parsed.bodyText)
        assertEquals(1, parsed.media.size)
        assertEquals("IMAGE", parsed.media[0].kind)
        assertEquals("https://scontent-tpe5-1.xx.fbcdn.net/v/photo.jpg?x=1&y=2", parsed.media[0].remoteUrl)

        val htmlWithLookaside = """
            <html><head>
            <meta property="og:description" content="Only text" />
            <meta property="og:image" content="https://lookaside.fbsbx.com/lookaside/crawler/media/?media_id=123" />
            </head></html>
        """.trimIndent()

        val parsedLookaside = FacebookHtmlParser.parse(htmlWithLookaside, "https://www.facebook.com/share/p/abc/")!!
        assertEquals("Only text", parsedLookaside.bodyText)
        assertTrue(parsedLookaside.media.isEmpty())
    }
}
