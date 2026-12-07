package com.reater.app.data.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import com.reater.app.R
import com.reater.app.data.remote.MediaDownloader
import com.reater.app.data.repository.ThreadPostRepository
import com.reater.app.di.NetworkModule
import com.reater.app.domain.AudioMetaStore
import com.reater.app.notify.NotifyCenter
import com.reater.app.ui.player.AudioVideoComposer
import com.reater.app.ui.player.Mp4TagWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 媒體匯出與系統相簿／音樂庫寫入管理層：
 * 收斂圖片/影片/音訊儲存、音訊嵌入標籤、封面歌詞影片合成、背景匯出通知與暫存下載。
 */
object MediaExportManager {

    private val backgroundExportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val backgroundExportSeq = AtomicInteger(0)

    private val downloadClient: OkHttpClient by lazy {
        NetworkModule.baseClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    /**
     * 把本機圖片檔存到系統相簿（Pictures/Reater）。
     * API 29+ 走 MediaStore（免權限）；以下版本存 App 外部 Pictures 並通知 MediaScanner。
     */
    fun saveImageToGallery(context: Context, localFile: File?): Boolean {
        val src = localFile?.takeIf { it.exists() && it.length() > 0 } ?: return false
        return copyFileToGallery(context, src, isVideo = false)
    }

    /**
     * 將圖片或影片儲存到系統相簿（Pictures/Reater 或 Movies/Reater）。
     * 若已有本機檔案直接轉存；若僅有遠端網址則於背景下載後轉存，並以 Toast 提示進度。
     */
    suspend fun saveMediaToGalleryWithFeedback(
        context: Context,
        isVideo: Boolean,
        localPath: String,
        remoteUrl: String,
        /** 純音訊（無視軌的 mp4）：存成 .m4a 進音樂資料庫，避免以影片身份在相簿顯示全黑 */
        isAudio: Boolean = false
    ) {
        val localFile = if (localPath.isNotBlank()) File(localPath).takeIf { it.exists() && it.length() > 0 } else null

        if (localFile == null && remoteUrl.isBlank()) {
            withContext(Dispatchers.Main) {
                Toast.makeText(context, context.getString(R.string.save_error_no_media), Toast.LENGTH_SHORT).show()
            }
            return
        }

        if (localFile != null) {
            val ok = withContext(Dispatchers.IO) {
                if (MediaDownloader.isTwitterGifMp4(remoteUrl) && localFile.extension.equals("mp4", ignoreCase = true)) {
                    val tmpGif = File(context.cacheDir, "reater_gif_${System.currentTimeMillis()}.gif")
                    if (Mp4ToGifConverter.convert(localFile, tmpGif)) {
                        try {
                            copyFileToGallery(context, tmpGif, isVideo = false, isAudio = false)
                        } finally {
                            runCatching { tmpGif.delete() }
                        }
                    } else {
                        copyFileToGallery(context, localFile, isVideo, isAudio)
                    }
                } else {
                    val exportAsVideo = isVideo && !localFile.extension.equals("gif", ignoreCase = true)
                    copyFileToGallery(context, localFile, exportAsVideo, isAudio)
                }
            }
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    context,
                    if (ok) (if (isAudio) context.getString(R.string.save_done_music) else context.getString(R.string.save_done_gallery))
                    else context.getString(R.string.save_error),
                    Toast.LENGTH_SHORT
                ).show()
            }
            return
        }

        // 需由遠端網址下載
        withContext(Dispatchers.Main) {
            val what = when {
                isAudio -> context.getString(R.string.save_type_audio)
                isVideo -> context.getString(R.string.save_type_video)
                else -> context.getString(R.string.save_type_image)
            }
            Toast.makeText(context, context.getString(R.string.save_downloading_what, what), Toast.LENGTH_SHORT).show()
        }

        val ok = withContext(Dispatchers.IO) {
            val downloaded = downloadToTemp(context, remoteUrl, isVideo, isAudio) ?: return@withContext false
            try {
                if (MediaDownloader.isTwitterGifMp4(remoteUrl) && downloaded.extension.equals("mp4", ignoreCase = true)) {
                    val tmpGif = File(context.cacheDir, "reater_gif_${System.currentTimeMillis()}.gif")
                    if (Mp4ToGifConverter.convert(downloaded, tmpGif)) {
                        try {
                            copyFileToGallery(context, tmpGif, isVideo = false, isAudio = false)
                        } finally {
                            runCatching { tmpGif.delete() }
                        }
                    } else {
                        copyFileToGallery(context, downloaded, isVideo, isAudio)
                    }
                } else {
                    val exportAsVideo = isVideo && !downloaded.extension.equals("gif", ignoreCase = true)
                    copyFileToGallery(context, downloaded, exportAsVideo, isAudio)
                }
            } finally {
                runCatching { downloaded.delete() }
            }
        }

        withContext(Dispatchers.Main) {
            Toast.makeText(
                context,
                if (ok) (if (isAudio) context.getString(R.string.save_done_music) else context.getString(R.string.save_done_gallery))
                else context.getString(R.string.save_error_network),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    /**
     * 將音訊貼文匯出成「音樂版 .m4a」：純音訊 + ilst metadata（©nam 曲名/©ART 歌手/
     * ©lyr 歌詞/covr 封面），內部先寫暫存檔再進音樂資料庫。
     */
    suspend fun exportAudioAsTaggedMusicWithFeedback(
        context: Context,
        localPath: String,
        remoteUrl: String,
        posterUrl: String,
        audioMetaJson: String,
        refreshSources: (suspend () -> ThreadPostRepository.RefreshedAudioSources?)? = null
    ): Boolean {
        var audioUrl = remoteUrl
        var coverUrl = posterUrl
        var metaJson = audioMetaJson
        var audioFile = resolveAudioSourceFile(context, localPath, audioUrl)
        if (audioFile == null && refreshSources != null) {
            // 網址過期/無本機檔：重抓貼文換新網址與新 metadata 後重試
            refreshSources()?.let { fresh ->
                audioUrl = fresh.audioUrl
                coverUrl = fresh.posterUrl
                metaJson = fresh.audioMetaJson
                audioFile = resolveAudioSourceFile(context, localPath = "", remoteUrl = audioUrl)
            }
        }
        if (audioFile == null) {
            withContext(Dispatchers.Main) {
                Toast.makeText(context, context.getString(R.string.save_error_audio_unavailable), Toast.LENGTH_SHORT).show()
            }
            return false
        }
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                val meta = AudioMetaStore.decode(metaJson)
                val coverBitmap = withTimeout(30_000L) { loadCoverBitmap(context, coverUrl) }
                val coverJpeg = coverBitmap?.let { bm ->
                    try {
                        ByteArrayOutputStream(256 * 1024).use { bos ->
                            bm.compress(Bitmap.CompressFormat.JPEG, 88, bos)
                            bos.toByteArray()
                        }
                    } finally {
                        runCatching { bm.recycle() }
                    }
                }
                val tagged = File(context.cacheDir, "reater_tag_${System.currentTimeMillis()}.m4a")
                val embedOk = Mp4TagWriter.embed(
                    audioFile, tagged,
                    Mp4TagWriter.Tags(
                        title = meta?.title.orEmpty(),
                        artist = meta?.artist.orEmpty(),
                        lyrics = meta?.let { AudioMetaStore.lyricsText(it) }.orEmpty(),
                        coverJpeg = coverJpeg
                    )
                )
                if (!embedOk) {
                    // 不支援的結構：回退乾淨 .m4a（無 metadata）
                    copyFileToGallery(context, audioFile, isVideo = false, isAudio = true)
                } else {
                    try {
                        copyFileToGallery(context, tagged, isVideo = false, isAudio = true)
                    } finally {
                        runCatching { tagged.delete() }
                    }
                }
            }.getOrDefault(false)
        }
        withContext(Dispatchers.Main) {
            Toast.makeText(
                context,
                if (ok) context.getString(R.string.save_done_music_with_meta) else context.getString(R.string.save_error_audio_check),
                Toast.LENGTH_SHORT
            ).show()
        }
        return ok
    }

    /**
     * 背景執行音訊匯出（「音樂版 .m4a」或「影片版 .mp4」）：
     * 立即推送「執行中」系統通知與 Toast 提示，不阻斷使用者關閉檢視器或滑動檢閱其他內容。
     */
    fun startBackgroundAudioExport(
        context: Context,
        isVideo: Boolean,
        localPath: String,
        remoteUrl: String,
        posterUrl: String,
        audioMetaJson: String = "",
        refreshSources: (suspend () -> ThreadPostRepository.RefreshedAudioSources?)? = null
    ) {
        val appContext = context.applicationContext
        val notifId = NotifyCenter.EXPORT_NOTIF_BASE + (backgroundExportSeq.getAndIncrement() % 1000)
        Toast.makeText(
            appContext,
            appContext.getString(R.string.video_export_background_started),
            Toast.LENGTH_SHORT
        ).show()
        NotifyCenter.postMediaExportRunning(appContext, notifId, isVideo)

        backgroundExportScope.launch {
            var success = false
            var message = ""
            try {
                if (isVideo) {
                    AudioVideoComposer.clearFailure()
                    success = exportAudioAsCoverVideoWithFeedback(
                        context = appContext,
                        localPath = localPath,
                        remoteUrl = remoteUrl,
                        posterUrl = posterUrl,
                        audioMetaJson = audioMetaJson,
                        refreshSources = refreshSources
                    )
                    message = when {
                        success -> appContext.getString(R.string.save_done_gallery_with_cover)
                        AudioVideoComposer.lastFailure.isNotBlank() -> appContext.getString(
                            R.string.save_error_compose_failed_reason,
                            AudioVideoComposer.lastFailure
                        )
                        else -> appContext.getString(R.string.save_error_compose_failed)
                    }
                } else {
                    success = exportAudioAsTaggedMusicWithFeedback(
                        context = appContext,
                        localPath = localPath,
                        remoteUrl = remoteUrl,
                        posterUrl = posterUrl,
                        audioMetaJson = audioMetaJson,
                        refreshSources = refreshSources
                    )
                    message = if (success) {
                        appContext.getString(R.string.save_done_music_with_meta)
                    } else {
                        appContext.getString(R.string.save_error_audio_check)
                    }
                }
            } catch (t: Throwable) {
                success = false
                message = t.message?.takeIf { it.isNotBlank() }
                    ?: appContext.getString(
                        if (isVideo) R.string.save_error_compose_failed else R.string.save_error_audio_check
                    )
            } finally {
                NotifyCenter.postMediaExportComplete(
                    context = appContext,
                    notifId = notifId,
                    isVideo = isVideo,
                    success = success,
                    message = message.ifBlank {
                        appContext.getString(
                            if (isVideo) R.string.save_error_compose_failed else R.string.save_error_audio_check
                        )
                    }
                )
            }
        }
    }

    /**
     * 將音訊貼文匯出成「影片版 .mp4」：封面圖合成為視訊軌 + 依歌詞時間軸疊上同步字幕
     * （文字自動換行，不超出畫面寬度），音訊重編碼為 AAC-LC（各裝置必解），
     * 進相簿可直接播放/分享。
     *
     * fbcdn 網址具時效性：本機無檔且下載失敗、或封面抓不到時，以 [refreshSources]
     * 重抓貼文換新網址/新歌詞後重試一次（詳情頁提供；null=不重抓）。
     */
    suspend fun exportAudioAsCoverVideoWithFeedback(
        context: Context,
        localPath: String,
        remoteUrl: String,
        posterUrl: String,
        audioMetaJson: String = "",
        refreshSources: (suspend () -> ThreadPostRepository.RefreshedAudioSources?)? = null
    ): Boolean {
        AudioVideoComposer.clearFailure()
        var audioUrl = remoteUrl
        var coverUrl = posterUrl
        var metaJson = audioMetaJson
        var refreshed = false
        var audioFile = resolveAudioSourceFile(context, localPath, audioUrl)
        if (audioFile == null && refreshSources != null && !refreshed) {
            refreshed = true
            val fresh = refreshSources()
            if (fresh != null) {
                audioUrl = fresh.audioUrl
                coverUrl = fresh.posterUrl
                metaJson = fresh.audioMetaJson
                audioFile = resolveAudioSourceFile(context, localPath = "", remoteUrl = audioUrl)
            }
        }
        if (audioFile == null) {
            withContext(Dispatchers.Main) {
                Toast.makeText(context, context.getString(R.string.save_error_audio_unavailable), Toast.LENGTH_SHORT).show()
            }
            return false
        }
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                if (metaJson.isBlank() && refreshSources != null && !refreshed) {
                    refreshed = true
                    refreshSources()?.let { fresh ->
                        if (fresh.audioMetaJson.isNotBlank()) metaJson = fresh.audioMetaJson
                        if (coverUrl.isBlank() && fresh.posterUrl.isNotBlank()) coverUrl = fresh.posterUrl
                    }
                }
                var cover = withTimeout(30_000L) { loadCoverBitmap(context, coverUrl) }
                if (cover == null && refreshSources != null && !refreshed) {
                    refreshed = true
                    val fresh = refreshSources()
                    if (fresh != null) {
                        coverUrl = fresh.posterUrl
                        if (fresh.audioMetaJson.isNotBlank()) metaJson = fresh.audioMetaJson
                        cover = withTimeout(30_000L) { loadCoverBitmap(context, coverUrl) }
                    }
                }
                if (cover == null) throw IllegalStateException("no cover")
                val lyrics = AudioMetaStore.decode(metaJson)
                    ?.lyrics
                    ?.map { AudioVideoComposer.Cue(it.text, it.startMs, it.endMs) }
                    .orEmpty()
                try {
                    val out = File(context.cacheDir, "reater_av_${System.currentTimeMillis()}.mp4")
                    val composed = AudioVideoComposer.compose(audioFile, cover, out, lyrics)
                    if (!composed) false else {
                        try {
                            copyFileToGallery(context, out, isVideo = true)
                        } finally {
                            runCatching { out.delete() }
                        }
                    }
                } finally {
                    runCatching { cover.recycle() }
                }
            }.getOrDefault(false)
        }
        withContext(Dispatchers.Main) {
            Toast.makeText(
                context,
                when {
                    ok -> context.getString(R.string.save_done_gallery_with_cover)
                    AudioVideoComposer.lastFailure.isNotBlank() -> context.getString(
                        R.string.save_error_compose_failed_reason,
                        AudioVideoComposer.lastFailure
                    )
                    else -> context.getString(R.string.save_error_compose_failed)
                },
                Toast.LENGTH_LONG
            ).show()
        }
        return ok
    }

    /** 音訊來源：本機檔優先；無本機檔時由遠端下載至暫存 */
    private suspend fun resolveAudioSourceFile(context: Context, localPath: String, remoteUrl: String): File? {
        val local = localPath.takeIf { it.isNotBlank() }
            ?.let { File(it) }?.takeIf { it.exists() && it.length() > 0 }
        if (local != null) return local
        if (remoteUrl.isBlank()) return null
        return withContext(Dispatchers.IO) { downloadToTemp(context, remoteUrl, isVideo = false, isAudio = true) }
    }

    /**
     * 載入封面位圖：http(s) 網址 → 下載至暫存再解碼；本機路徑直接解碼。
     * 失敗（含無網路）回 null。
     */
    private suspend fun loadCoverBitmap(context: Context, posterUrl: String): Bitmap? {
        if (posterUrl.isBlank()) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                if (posterUrl.startsWith("http")) {
                    val f = downloadToTemp(context, posterUrl, isVideo = false, isAudio = false)
                        ?: return@runCatching null
                    try {
                        BitmapFactory.decodeFile(f.absolutePath)
                    } finally {
                        runCatching { f.delete() }
                    }
                } else {
                    val f = File(posterUrl)
                    if (f.exists() && f.length() > 0) BitmapFactory.decodeFile(f.absolutePath) else null
                }
            }.getOrNull()
        }
    }

    fun copyFileToGallery(context: Context, src: File, isVideo: Boolean, isAudio: Boolean = false): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val ext = when {
                    src.extension.isBlank() -> if (isAudio) "m4a" else if (isVideo) "mp4" else "jpg"
                    // 音訊來源實為 mp4 容器：以 .m4a 存放，音樂 App 才能正確辨識
                    isAudio && src.extension.equals("mp4", ignoreCase = true) -> "m4a"
                    else -> src.extension
                }
                val mime = if (isAudio) {
                    when (ext.lowercase()) {
                        "mp3" -> "audio/mpeg"
                        "aac" -> "audio/aac"
                        "ogg" -> "audio/ogg"
                        else -> "audio/mp4"
                    }
                } else if (isVideo) {
                    when (ext.lowercase()) {
                        "webm" -> "video/webm"
                        "mkv" -> "video/x-matroska"
                        "3gp" -> "video/3gpp"
                        else -> "video/mp4"
                    }
                } else {
                    when (ext.lowercase()) {
                        "png" -> "image/png"
                        "webp" -> "image/webp"
                        "gif" -> "image/gif"
                        else -> "image/jpeg"
                    }
                }
                val relativeDir = when {
                    isAudio -> "${Environment.DIRECTORY_MUSIC}/Reater"
                    isVideo -> "${Environment.DIRECTORY_MOVIES}/Reater"
                    else -> "${Environment.DIRECTORY_PICTURES}/Reater"
                }
                val contentUri = when {
                    isAudio -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                    isVideo -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    else -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }

                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "reater_${System.currentTimeMillis()}.$ext")
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(contentUri, values) ?: return false
                resolver.openOutputStream(uri)?.use { out ->
                    src.inputStream().use { it.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                true
            } else {
                @Suppress("DEPRECATION")
                val pubDir = Environment.getExternalStoragePublicDirectory(
                    when {
                        isAudio -> Environment.DIRECTORY_MUSIC
                        isVideo -> Environment.DIRECTORY_MOVIES
                        else -> Environment.DIRECTORY_PICTURES
                    }
                )
                val dir = File(pubDir, "Reater").apply { if (!exists()) mkdirs() }
                val ext = when {
                    src.extension.isBlank() -> if (isAudio) "m4a" else if (isVideo) "mp4" else "jpg"
                    isAudio && src.extension.equals("mp4", ignoreCase = true) -> "m4a"
                    else -> src.extension
                }
                val dst = File(dir, "reater_${System.currentTimeMillis()}.$ext")
                src.copyTo(dst, overwrite = true)
                MediaScannerConnection.scanFile(context, arrayOf(dst.absolutePath), null, null)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun downloadToTemp(context: Context, url: String, isVideo: Boolean, isAudio: Boolean = false): File? {
        return try {
            val ext = when {
                url.contains(".mp4", ignoreCase = true) -> if (isAudio) "m4a" else "mp4"
                url.contains(".mov", ignoreCase = true) -> "mov"
                url.contains(".webp", ignoreCase = true) -> "webp"
                url.contains(".png", ignoreCase = true) -> "png"
                url.contains(".gif", ignoreCase = true) -> "gif"
                isAudio -> "m4a"
                isVideo -> "mp4"
                else -> "jpg"
            }
            val tmp = File(context.cacheDir, "reater_dl_${System.currentTimeMillis()}.$ext")
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36")
                .build()
            downloadClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body ?: return null
                tmp.outputStream().use { body.byteStream().copyTo(it) }
            }
            if (tmp.exists() && tmp.length() > 0) tmp else null
        } catch (_: Exception) {
            null
        }
    }
}
