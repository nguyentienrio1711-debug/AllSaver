package com.allsaver.app.core

enum class SocialPlatform(val displayName: String) {
    YOUTUBE("YouTube"),
    FACEBOOK("Facebook"),
    TIKTOK("TikTok"),
    INSTAGRAM("Instagram"),
    TWITTER_X("X / Twitter"),
    VIMEO("Vimeo"),
    REDDIT("Reddit"),
    OTHER("Mạng xã hội / Web")
}

enum class VideoQualityPreset(val label: String, val formatSelector: String, val isAudioOnly: Boolean = false) {
    BEST_MP4(
        "Tốt nhất (MP4)",
        "bestvideo[ext=mp4]+bestaudio[ext=m4a]/bestvideo+bestaudio/best[ext=mp4]/best"
    ),
    HD_1080(
        "Full HD 1080p",
        "bestvideo[height<=1080][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=1080]+bestaudio/best[height<=1080]/best"
    ),
    HD_720(
        "HD 720p",
        "bestvideo[height<=720][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=720]+bestaudio/best[height<=720]/best"
    ),
    SD_480(
        "SD 480p",
        "bestvideo[height<=480][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=480]+bestaudio/best[height<=480]/best"
    ),
    AUDIO_MP3(
        "Chỉ âm thanh (MP3)",
        "bestaudio/best",
        isAudioOnly = true
    )
}

object SocialPlatformDetector {
    private val URL_REGEX = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)

    fun extractFirstUrl(text: String): String? {
        return URL_REGEX.find(text.trim())?.value?.trimEnd('.', ',', ';', ')', ']')
    }

    fun detectPlatform(url: String): SocialPlatform {
        val lower = url.lowercase()
        return when {
            lower.contains("youtube.com") || lower.contains("youtu.be") -> SocialPlatform.YOUTUBE
            lower.contains("facebook.com") || lower.contains("fb.watch") || lower.contains("fb.com") -> SocialPlatform.FACEBOOK
            lower.contains("tiktok.com") || lower.contains("douyin.com") -> SocialPlatform.TIKTOK
            lower.contains("instagram.com") -> SocialPlatform.INSTAGRAM
            lower.contains("twitter.com") || lower.contains("x.com") -> SocialPlatform.TWITTER_X
            lower.contains("vimeo.com") -> SocialPlatform.VIMEO
            lower.contains("reddit.com") || lower.contains("redd.it") -> SocialPlatform.REDDIT
            else -> SocialPlatform.OTHER
        }
    }

    fun formatDuration(seconds: Long): String {
        if (seconds <= 0) return "--:--"
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return "%.1f KB".format(kb)
        val mb = kb / 1024.0
        if (mb < 1024) return "%.1f MB".format(mb)
        val gb = mb / 1024.0
        return "%.2f GB".format(gb)
    }
}
