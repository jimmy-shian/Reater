package com.reater.app.data.remote.threads

import com.reater.app.domain.InlineStickerStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ThreadsSjsParserInlineStickerTest {

    @Test
    fun parsesInlineStickerFromThreadsTextFragmentsAndRoundTripsStore() {
        val stickerUrl = "https://media1.giphy.com/media/v1/criVbVHRZSc5rbzMrN/200.gif"
        val block = """
            {"require":[["ScheduledServerJS","handle",null,[{
              "__bbox":{"result":{"data":{"data":{"edges":[{
                "node":{"thread_items":[{"post":{
                  "code":"DgkqMDuH_Cu",
                  "user":{"username":"yesolve.studio","full_name":"yesolve.studio"},
                  "caption":{"text":"有點奇幻\u25a1"},
                  "text_post_app_info":{
                    "text_fragments":{"fragments":[
                      {"fragment_type":"plaintext","plaintext":"有點奇幻"},
                      {"fragment_type":"inline_sticker","plaintext":"\u25a1",
                       "inline_sticker_fragment":{"sticker_id":"criVbVHRZSc5rbzMrN","sticker_url":"$stickerUrl"}}
                    ]}
                  }
                }}]}
              }]}}}}
            }]]]}
        """.trimIndent()

        val parsed = ThreadsSjsParser.parseBlocks(listOf(block), "DgkqMDuH_Cu")
        assertNotNull(parsed)
        assertEquals("有點奇幻□", parsed!!.bodyText)
        assertEquals(1, parsed.inlineStickers.size)
        assertEquals(stickerUrl, parsed.inlineStickers[0].remoteUrl)

        val stored = InlineStickerStore.withInlineStickers(
            rawJson = """{"code":"DgkqMDuH_Cu"}""",
            postStickers = listOf(InlineStickerStore.InlineSticker(stickerUrl, "/local/sticker.gif")),
            commentStickers = mapOf("c1" to listOf(InlineStickerStore.InlineSticker(stickerUrl, "/local/c1.gif")))
        )
        val postRead = InlineStickerStore.readPostStickers(stored)
        assertEquals(1, postRead.size)
        assertEquals(stickerUrl, postRead[0].remoteUrl)
        assertEquals("/local/sticker.gif", postRead[0].localPath)

        val commentRead = InlineStickerStore.readCommentStickers(stored)
        assertEquals(1, commentRead["c1"]?.size)
        assertEquals("/local/c1.gif", commentRead["c1"]?.first()?.localPath)
    }
}
