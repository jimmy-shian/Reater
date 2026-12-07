package com.reater.app.data.remote.threads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ThreadsSjsParserCarouselTest {

    @Test
    fun parsesCarouselWithMoreThanSixMediaItems() {
        val itemsJson = (1..12).joinToString(",") { idx ->
            """{"image_versions2":{"candidates":[{"url":"https://scontent-tpe1-1.cdninstagram.com/v/photo_$idx.jpg","width":1080,"height":1350}]}}"""
        }
        val block = """
            {"require":[["ScheduledServerJS","handle",null,[{
              "__bbox":{"result":{"data":{"data":{"edges":[{
                "node":{"thread_items":[{"post":{
                  "code":"DgkLPLvobCG",
                  "user":{"username":"0724xu","full_name":"0724xu"},
                  "caption":{"text":"carousel test"},
                  "carousel_media":[$itemsJson]
                }}]}
              }]}}}}
            }]]]}
        """.trimIndent()

        val parsed = ThreadsSjsParser.parseBlocks(listOf(block), "DgkLPLvobCG")
        assertNotNull(parsed)
        assertEquals(12, parsed!!.media.size)
        assertEquals("https://scontent-tpe1-1.cdninstagram.com/v/photo_1.jpg", parsed.media.first().remoteUrl)
        assertEquals("https://scontent-tpe1-1.cdninstagram.com/v/photo_12.jpg", parsed.media.last().remoteUrl)
    }
}
