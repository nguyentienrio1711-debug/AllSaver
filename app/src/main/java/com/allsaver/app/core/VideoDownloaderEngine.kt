package com.allsaver.app.core

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class VideoMetadata(
    val url: String,
    val title: String,
    val uploader: String,
    val durationSeconds: Long,
    val platform: SocialPlatform,
    val thumbnailUrl: String?
)

data class VideoDownloadProgress(
    val progressPercent: Float,
    val etaSeconds: Long,
    val statusLine: String
)

data class VideoDownloadResult(
    val outputFile: File?,
    val contentUri: Uri?,
    val displayPath: String,
    val title: String,
    val platform: SocialPlatform,
    val sizeBytes: Long
)

class VideoDownloaderEngine(private val context: Context) {

    fun getOutputDirectory(isAudioOnly: Boolean): File {
        val baseDir = if (isAudioOnly) {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
        } else {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
        }
        val dir = File(baseDir, "AllSaver")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    private fun getStagingDir(processId: String): File {
        val dir = File(context.cacheDir, "ytdl_staging/$processId")
        dir.mkdirs()
        return dir
    }

    suspend fun fetchVideoInfo(rawUrl: String): VideoMetadata = withContext(Dispatchers.IO) {
        val url = SocialPlatformDetector.extractFirstUrl(rawUrl) ?: rawUrl.trim()
        require(url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
            "Đường link video không hợp lệ"
        }

        val info = YoutubeDL.getInstance().getInfo(url)
        VideoMetadata(
            url = url,
            title = info.title ?: "Video không có tiêu đề",
            uploader = info.uploader ?: info.extractorKey ?: "Không rõ",
            durationSeconds = info.duration.toLong(),
            platform = SocialPlatformDetector.detectPlatform(url),
            thumbnailUrl = info.thumbnail
        )
    }

    suspend fun downloadVideo(
        rawUrl: String,
        quality: VideoQualityPreset,
        processId: String = UUID.randomUUID().toString(),
        onProgress: (VideoDownloadProgress) -> Unit = {}
    ): VideoDownloadResult = withContext(Dispatchers.IO) {
        val url = SocialPlatformDetector.extractFirstUrl(rawUrl) ?: rawUrl.trim()
        require(url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
            "Đường link video không hợp lệ"
        }

        // Download into app-private cache first so yt-dlp/ffmpeg always have POSIX write access (Android 10-15 Scoped Storage)
        val stagingDir = getStagingDir(processId)
        try {
            val request = YoutubeDLRequest(url).apply {
                addOption("-o", "${stagingDir.absolutePath}/%(title).80s [%(id)s].%(ext)s")
                addOption("--no-playlist")
                addOption("--restrict-filenames")
                addOption("-f", quality.formatSelector)
                if (quality.isAudioOnly) {
                    addOption("-x")
                    addOption("--audio-format", "mp3")
                    addOption("--audio-quality", "0")
                } else {
                    addOption("--merge-output-format", "mp4")
                }
                addOption("--no-check-certificates")
                addOption(
                    "--user-agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                )
            }

            YoutubeDL.getInstance().execute(request, processId) { progress, etaInSeconds, line ->
                onProgress(
                    VideoDownloadProgress(
                        progressPercent = progress.coerceIn(0f, 100f),
                        etaSeconds = etaInSeconds,
                        statusLine = line ?: ""
                    )
                )
            }

            val stagedFile = stagingDir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                ?.maxByOrNull { it.lastModified() }
                ?: throw IllegalStateException("Tải xong nhưng không tìm thấy file đầu ra")

            val sizeBytes = stagedFile.length()
            val title = stagedFile.nameWithoutExtension
            val platform = SocialPlatformDetector.detectPlatform(url)

            return@withContext exportToMediaStoreOrPublicDir(stagedFile, quality.isAudioOnly, title, platform, sizeBytes)
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    private fun exportToMediaStoreOrPublicDir(
        stagedFile: File,
        isAudioOnly: Boolean,
        title: String,
        platform: SocialPlatform,
        sizeBytes: Long
    ): VideoDownloadResult {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val collection = if (isAudioOnly) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
            val relPath = if (isAudioOnly) {
                "${Environment.DIRECTORY_MUSIC}/AllSaver"
            } else {
                "${Environment.DIRECTORY_MOVIES}/AllSaver"
            }
            val mimeType = if (isAudioOnly) "audio/mpeg" else "video/mp4"

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, stagedFile.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val uri = resolver.insert(collection, values)
            if (uri != null) {
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        stagedFile.inputStream().use { input ->
                            input.copyTo(out, bufferSize = 16384)
                        }
                    } ?: throw IllegalStateException("Không thể mở luồng ghi MediaStore")

                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)

                    // Also keep reference if public path is readable
                    val publicFile = File(getOutputDirectory(isAudioOnly), stagedFile.name).takeIf { it.exists() }
                    return VideoDownloadResult(
                        outputFile = publicFile,
                        contentUri = uri,
                        displayPath = "$relPath/${stagedFile.name}",
                        title = title,
                        platform = platform,
                        sizeBytes = sizeBytes
                    )
                } catch (e: Exception) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw e
                }
            }
        }

        // Android 9 and below (or fallback)
        val outDir = getOutputDirectory(isAudioOnly)
        val destFile = File(outDir, stagedFile.name)
        stagedFile.copyTo(destFile, overwrite = true)
        MediaScannerConnection.scanFile(context, arrayOf(destFile.absolutePath), null, null)

        return VideoDownloadResult(
            outputFile = destFile,
            contentUri = null,
            displayPath = destFile.absolutePath,
            title = title,
            platform = platform,
            sizeBytes = sizeBytes
        )
    }

    fun cancelDownload(processId: String) {
        runCatching { YoutubeDL.getInstance().destroyProcessById(processId) }
    }

    suspend fun updateEngine(): YoutubeDL.UpdateStatus? = withContext(Dispatchers.IO) {
        YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE)
    }
}
