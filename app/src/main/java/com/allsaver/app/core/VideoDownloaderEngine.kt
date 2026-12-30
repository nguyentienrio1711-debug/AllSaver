package com.allsaver.app.core

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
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
    val outputFile: File,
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
        if (!dir.exists() && !dir.mkdirs()) {
            // Fallback to app-specific external dir if public storage is restricted
            val fallback = File(context.getExternalFilesDir(null), "AllSaverMedia")
            fallback.mkdirs()
            return fallback
        }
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

        val outDir = getOutputDirectory(quality.isAudioOnly)
        val beforeFiles = outDir.listFiles()?.map { it.name }?.toSet() ?: emptySet()

        val request = YoutubeDLRequest(url).apply {
            addOption("-o", "${outDir.absolutePath}/%(title).80s [%(id)s].%(ext)s")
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
            // Improve compatibility with TikTok/Facebook/YouTube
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

        val afterFiles = outDir.listFiles()?.filter { it.isFile } ?: emptyList()
        val newFile = afterFiles
            .filter { it.name !in beforeFiles }
            .maxByOrNull { it.lastModified() }
            ?: afterFiles.maxByOrNull { it.lastModified() }
            ?: throw IllegalStateException("Tải xong nhưng không tìm thấy file đầu ra")

        // Notify Android MediaStore so the video appears in Gallery immediately
        MediaScannerConnection.scanFile(
            context,
            arrayOf(newFile.absolutePath),
            null,
            null
        )

        VideoDownloadResult(
            outputFile = newFile,
            title = newFile.nameWithoutExtension,
            platform = SocialPlatformDetector.detectPlatform(url),
            sizeBytes = newFile.length()
        )
    }

    fun cancelDownload(processId: String) {
        runCatching { YoutubeDL.getInstance().destroyProcessById(processId) }
    }

    suspend fun updateEngine(): YoutubeDL.UpdateStatus? = withContext(Dispatchers.IO) {
        YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE)
    }
}
