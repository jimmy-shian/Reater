package com.reater.app.domain

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object InlineStickerStore {
    private const val POST_KEY = "inline_stickers"
    private const val COMMENT_KEY = "comment_inline_stickers"
    const val PLACEHOLDER_CHAR = '\u25A1'

    data class InlineSticker(
        val remoteUrl: String,
        val localPath: String = ""
    ) {
        fun bestSource(): Any =
            if (localPath.isNotBlank() && File(localPath).exists()) File(localPath) else remoteUrl
    }

    fun withInlineStickers(
        rawJson: String,
        postStickers: List<InlineSticker>,
        commentStickers: Map<String, List<InlineSticker>> = emptyMap()
    ): String {
        val nonEmptyComments = commentStickers.filterValues { it.isNotEmpty() }
        if (postStickers.isEmpty() && nonEmptyComments.isEmpty()) return rawJson
        val root = runCatching { JSONObject(rawJson) }.getOrElse { JSONObject() }
        if (postStickers.isNotEmpty()) {
            root.put(POST_KEY, encodeList(postStickers))
        }
        if (nonEmptyComments.isNotEmpty()) {
            val mapObj = JSONObject()
            for ((k, list) in nonEmptyComments) {
                mapObj.put(k, encodeList(list))
            }
            root.put(COMMENT_KEY, mapObj)
        }
        return root.toString()
    }

    fun readPostStickers(rawJson: String): List<InlineSticker> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONObject(rawJson).optJSONArray(POST_KEY) ?: return emptyList()
            decodeList(arr)
        }.getOrDefault(emptyList())
    }

    fun readCommentStickers(rawJson: String): Map<String, List<InlineSticker>> {
        if (rawJson.isBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(rawJson).optJSONObject(COMMENT_KEY) ?: return emptyMap()
            val out = LinkedHashMap<String, List<InlineSticker>>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val arr = obj.optJSONArray(key) ?: continue
                val decoded = decodeList(arr)
                if (decoded.isNotEmpty()) out[key] = decoded
            }
            out
        }.getOrDefault(emptyMap())
    }

    private fun encodeList(list: List<InlineSticker>): JSONArray {
        val arr = JSONArray()
        for (s in list) {
            if (s.remoteUrl.isBlank() && s.localPath.isBlank()) continue
            val o = JSONObject()
            o.put("u", s.remoteUrl)
            if (s.localPath.isNotBlank()) o.put("p", s.localPath)
            arr.put(o)
        }
        return arr
    }

    private fun decodeList(arr: JSONArray): List<InlineSticker> {
        val out = ArrayList<InlineSticker>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val u = o.optString("u").trim()
            val p = o.optString("p").trim()
            if (u.isNotBlank() || p.isNotBlank()) {
                out.add(InlineSticker(remoteUrl = u, localPath = p))
            }
        }
        return out
    }
}
