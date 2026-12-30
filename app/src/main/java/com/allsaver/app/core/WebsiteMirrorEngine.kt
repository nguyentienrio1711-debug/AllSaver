package com.allsaver.app.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

data class WebsiteCrawlConfig(
    val url: String,
    val maxPages: Int = 100,
    val maxDepth: Int = 3,
    val includeExternalAssets: Boolean = true,
    val sameDomainOnly: Boolean = true
)

data class WebsiteCrawlProgress(
    val pagesDownloaded: Int,
    val pagesQueued: Int,
    val assetsDownloaded: Int,
    val totalBytes: Long,
    val currentUrl: String,
    val errorsCount: Int
)

data class WebsiteCrawlResult(
    val siteDir: File,
    val indexFile: File,
    val title: String,
    val rootUrl: String,
    val pageCount: Int,
    val assetCount: Int,
    val totalBytes: Long,
    val errorsCount: Int
)

class WebsiteMirrorEngine(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
) {
    companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val NON_HTML_EXTENSIONS = setOf(
            "pdf", "zip", "rar", "7z", "tar", "gz", "exe", "apk", "dmg",
            "mp4", "mkv", "avi", "mov", "webm", "mp3", "wav", "ogg", "flac",
            "jpg", "jpeg", "png", "gif", "webp", "svg", "ico", "woff", "woff2", "ttf", "eot"
        )

        private val CSS_URL_REGEX = Regex("""url\(\s*(['"]?)([^)'"]+)\1\s*\)""", RegexOption.IGNORE_CASE)
        private val CSS_IMPORT_REGEX = Regex("""@import\s+(?:url\(\s*)?(['"])([^'"]+)\1\s*\)?""", RegexOption.IGNORE_CASE)

        fun normalizeInputUrl(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            return if (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                trimmed
            } else {
                "https://$trimmed"
            }
        }

        fun stripFragment(url: String): Pair<String, String?> {
            val idx = url.indexOf('#')
            return if (idx >= 0) {
                url.substring(0, idx) to url.substring(idx)
            } else {
                url to null
            }
        }

        fun shortHash(input: String): String {
            val md = MessageDigest.getInstance("SHA-256")
            val bytes = md.digest(input.toByteArray(Charsets.UTF_8))
            return bytes.take(5).joinToString("") { "%02x".format(it) }
        }

        fun sanitizeName(raw: String, maxLen: Int = 40): String {
            val cleaned = raw.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .replace(Regex("_+"), "_")
                .trim('_')
            return if (cleaned.isEmpty()) "file" else cleaned.take(maxLen)
        }

        fun zipDirectory(sourceDir: File, zipFile: File) {
            zipFile.parentFile?.mkdirs()
            ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
                val basePath = sourceDir.canonicalPath
                sourceDir.walkTopDown().filter { it.isFile }.forEach { file ->
                    val entryName = file.canonicalPath.removePrefix(basePath).trimStart(File.separatorChar)
                    zos.putNextEntry(ZipEntry(entryName))
                    FileInputStream(file).use { fis ->
                        fis.copyTo(zos, bufferSize = 8192)
                    }
                    zos.closeEntry()
                }
            }
        }
    }

    private data class PageTask(val url: String, val depth: Int)

    suspend fun mirrorWebsite(
        config: WebsiteCrawlConfig,
        outputDir: File,
        onProgress: (WebsiteCrawlProgress) -> Unit = {}
    ): WebsiteCrawlResult = withContext(Dispatchers.IO) {
        val startUrl = normalizeInputUrl(config.url)
        require(startUrl.isNotBlank()) { "URL không hợp lệ" }

        outputDir.mkdirs()
        File(outputDir, "pages").mkdirs()
        File(outputDir, "assets/css").mkdirs()
        File(outputDir, "assets/js").mkdirs()
        File(outputDir, "assets/media").mkdirs()

        val rootHost = runCatching { URI(startUrl).host?.lowercase()?.removePrefix("www.") }.getOrNull()
            ?: throw IllegalArgumentException("Không thể phân tích tên miền từ URL: $startUrl")

        val urlToLocalPath = HashMap<String, String>()
        val queuedOrVisitedPages = HashSet<String>()
        val downloadedAssets = HashMap<String, String>()
        val queue = ArrayDeque<PageTask>()

        val (cleanStartUrl, _) = stripFragment(startUrl)
        urlToLocalPath[cleanStartUrl] = "index.html"
        queuedOrVisitedPages.add(cleanStartUrl)
        queue.add(PageTask(cleanStartUrl, 0))

        var pagesDownloaded = 0
        var assetsDownloaded = 0
        var totalBytes = 0L
        var errorsCount = 0
        var siteTitle = rootHost

        fun isSameSite(url: String): Boolean {
            if (!config.sameDomainOnly) return true
            val host = runCatching { URI(url).host?.lowercase()?.removePrefix("www.") }.getOrNull() ?: return false
            return host == rootHost
        }

        fun assignPageLocalPath(url: String): String {
            return urlToLocalPath.getOrPut(url) {
                val uri = runCatching { URI(url) }.getOrNull()
                val rawSlug = uri?.path?.trim('/')?.substringAfterLast('/')?.substringBeforeLast('.') ?: "page"
                val slug = sanitizeName(rawSlug.ifBlank { "page" }, 32)
                "pages/${slug}_${shortHash(url)}.html"
            }
        }

        fun assignAssetLocalPath(url: String, contentType: String?, defaultFolder: String): String {
            return downloadedAssets.getOrPut(url) {
                val uri = runCatching { URI(url) }.getOrNull()
                val pathSegment = uri?.path?.substringAfterLast('/')?.substringBefore('?') ?: "asset"
                val baseName = sanitizeName(pathSegment.substringBeforeLast('.').ifBlank { "asset" }, 30)
                val extFromUrl = pathSegment.substringAfterLast('.', "").lowercase()
                    .takeIf { it.length in 2..5 && it.all(Char::isLetterOrDigit) }
                val ext = extFromUrl ?: guessExtensionFromMime(contentType) ?: when (defaultFolder) {
                    "css" -> "css"
                    "js" -> "js"
                    else -> "bin"
                }
                "assets/$defaultFolder/${baseName}_${shortHash(url)}.$ext"
            }
        }

        fun relativePath(fromLocalFile: String, toLocalFile: String): String {
            val fromDir = File(fromLocalFile).parentFile?.path?.replace('\\', '/') ?: ""
            if (fromDir.isEmpty()) return toLocalFile
            val fromParts = fromDir.split('/').filter { it.isNotEmpty() }
            val toParts = toLocalFile.split('/').filter { it.isNotEmpty() }
            var common = 0
            while (common < fromParts.size && common < toParts.size && fromParts[common] == toParts[common]) {
                common++
            }
            val ups = "../".repeat(fromParts.size - common)
            val rest = toParts.drop(common).joinToString("/")
            return ups + rest
        }

        suspend fun downloadBinaryOrText(url: String): Pair<ByteArray, String?>? {
            coroutineContext.ensureActive()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "*/*")
                .build()
            return try {
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        errorsCount++
                        return null
                    }
                    val bytes = resp.body?.bytes() ?: return null
                    val cType = resp.header("Content-Type")
                    bytes to cType
                }
            } catch (_: Exception) {
                errorsCount++
                null
            }
        }

        val cssInProgress = HashSet<String>()

        suspend fun downloadAsset(rawUrl: String, folderHint: String): String? {
            val (cleanUrl, _) = stripFragment(rawUrl)
            if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
                !cleanUrl.startsWith("https://", ignoreCase = true)
            ) {
                return null
            }
            if (!config.includeExternalAssets && !isSameSite(cleanUrl)) {
                return null
            }
            downloadedAssets[cleanUrl]?.let { return it }

            val result = downloadBinaryOrText(cleanUrl) ?: return null
            val (bytes, contentType) = result
            val isCss = folderHint == "css" || (contentType?.contains("text/css", ignoreCase = true) == true)
            val actualFolder = if (isCss) "css" else folderHint
            val localRel = assignAssetLocalPath(cleanUrl, contentType, actualFolder)
            val outFile = File(outputDir, localRel)
            outFile.parentFile?.mkdirs()

            if (isCss && cssInProgress.add(cleanUrl)) {
                var cssText = bytes.toString(Charsets.UTF_8)
                // Collect all url(...) and @import refs first so we can call suspend downloadAsset
                val refs = mutableListOf<String>()
                CSS_IMPORT_REGEX.findAll(cssText).forEach { refs.add(it.groupValues[2].trim()) }
                CSS_URL_REGEX.findAll(cssText).forEach { refs.add(it.groupValues[2].trim()) }

                val refMap = HashMap<String, String>()
                for (ref in refs.distinct()) {
                    if (ref.startsWith("data:", ignoreCase = true)) continue
                    val abs = resolveUrl(cleanUrl, ref) ?: continue
                    val hint = if (ref.endsWith(".css", ignoreCase = true)) "css" else "media"
                    val subLocal = downloadAsset(abs, hint)
                    if (subLocal != null) {
                        refMap[ref] = relativePath(localRel, subLocal)
                    }
                }

                cssText = CSS_IMPORT_REGEX.replace(cssText) { match ->
                    val ref = match.groupValues[2].trim()
                    val rel = refMap[ref]
                    if (rel != null) "@import url(\"$rel\")" else match.value
                }
                cssText = CSS_URL_REGEX.replace(cssText) { match ->
                    val ref = match.groupValues[2].trim()
                    val rel = refMap[ref]
                    if (rel != null) "url(\"$rel\")" else match.value
                }
                outFile.writeText(cssText, Charsets.UTF_8)
                totalBytes += cssText.toByteArray(Charsets.UTF_8).size
            } else {
                outFile.writeBytes(bytes)
                totalBytes += bytes.size
            }

            assetsDownloaded++
            return localRel
        }

        while (queue.isNotEmpty() && pagesDownloaded < config.maxPages) {
            coroutineContext.ensureActive()
            val task = queue.removeFirst()

            onProgress(
                WebsiteCrawlProgress(
                    pagesDownloaded = pagesDownloaded,
                    pagesQueued = queue.size,
                    assetsDownloaded = assetsDownloaded,
                    totalBytes = totalBytes,
                    currentUrl = task.url,
                    errorsCount = errorsCount
                )
            )

            val fetched = downloadBinaryOrText(task.url) ?: continue
            val (bytes, contentType) = fetched
            val isHtml = contentType == null ||
                contentType.contains("text/html", ignoreCase = true) ||
                contentType.contains("application/xhtml", ignoreCase = true)

            if (!isHtml) {
                // Save non-HTML target as media asset
                val localAsset = assignAssetLocalPath(task.url, contentType, "media")
                File(outputDir, localAsset).apply {
                    parentFile?.mkdirs()
                    writeBytes(bytes)
                }
                totalBytes += bytes.size
                assetsDownloaded++
                continue
            }

            val currentLocalPath = urlToLocalPath[task.url] ?: assignPageLocalPath(task.url)
            val html = bytes.toString(Charsets.UTF_8)
            val doc: Document = Jsoup.parse(html, task.url)

            if (pagesDownloaded == 0) {
                siteTitle = doc.title().takeIf { it.isNotBlank() } ?: rootHost
            }

            // 1. Collect & download CSS stylesheets
            doc.select("link[rel~=(?i)stylesheet], link[rel~=(?i)icon], link[rel~=(?i)apple-touch-icon]")
                .forEach { el ->
                    val abs = el.absUrl("href")
                    if (abs.isNotBlank()) {
                        val hint = if (el.attr("rel").contains("stylesheet", ignoreCase = true)) "css" else "media"
                        val local = downloadAsset(abs, hint)
                        if (local != null) {
                            el.attr("href", relativePath(currentLocalPath, local))
                        }
                    }
                }

            // 2. Scripts
            doc.select("script[src]").forEach { el ->
                val abs = el.absUrl("src")
                if (abs.isNotBlank()) {
                    val local = downloadAsset(abs, "js")
                    if (local != null) {
                        el.attr("src", relativePath(currentLocalPath, local))
                    }
                }
            }

            // 3. Images, Video, Audio, Source
            doc.select("img[src], video[src], audio[src], source[src]").forEach { el ->
                val abs = el.absUrl("src")
                if (abs.isNotBlank()) {
                    val local = downloadAsset(abs, "media")
                    if (local != null) {
                        el.attr("src", relativePath(currentLocalPath, local))
                    }
                }
            }
            doc.select("img[data-src]").forEach { el ->
                val abs = el.absUrl("data-src")
                if (abs.isNotBlank()) {
                    val local = downloadAsset(abs, "media")
                    if (local != null) {
                        val rel = relativePath(currentLocalPath, local)
                        el.attr("data-src", rel)
                        if (el.attr("src").isBlank()) el.attr("src", rel)
                    }
                }
            }
            doc.select("video[poster]").forEach { el ->
                val abs = el.absUrl("poster")
                if (abs.isNotBlank()) {
                    val local = downloadAsset(abs, "media")
                    if (local != null) {
                        el.attr("poster", relativePath(currentLocalPath, local))
                    }
                }
            }
            doc.select("img[srcset], source[srcset]").forEach { el ->
                val srcset = el.attr("srcset")
                if (srcset.isNotBlank()) {
                    val parts = srcset.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    val newParts = mutableListOf<String>()
                    for (part in parts) {
                        val tokens = part.split(Regex("\\s+"), limit = 2)
                        val rawRef = tokens[0]
                        val descriptor = tokens.getOrNull(1)
                        val abs = resolveUrl(task.url, rawRef)
                        val local = if (abs != null) downloadAsset(abs, "media") else null
                        if (local != null) {
                            val rel = relativePath(currentLocalPath, local)
                            newParts.add(if (descriptor != null) "$rel $descriptor" else rel)
                        } else {
                            newParts.add(part)
                        }
                    }
                    el.attr("srcset", newParts.joinToString(", "))
                }
            }

            // 4. Inline style url(...)
            doc.select("[style]").forEach { el ->
                val styleVal = el.attr("style")
                if (styleVal.contains("url(", ignoreCase = true)) {
                    val refs = CSS_URL_REGEX.findAll(styleVal).map { it.groupValues[2].trim() }.distinct().toList()
                    val refMap = HashMap<String, String>()
                    for (ref in refs) {
                        if (ref.startsWith("data:", ignoreCase = true)) continue
                        val abs = resolveUrl(task.url, ref) ?: continue
                        val local = downloadAsset(abs, "media")
                        if (local != null) {
                            refMap[ref] = relativePath(currentLocalPath, local)
                        }
                    }
                    if (refMap.isNotEmpty()) {
                        val updated = CSS_URL_REGEX.replace(styleVal) { m ->
                            val rel = refMap[m.groupValues[2].trim()]
                            if (rel != null) "url(\"$rel\")" else m.value
                        }
                        el.attr("style", updated)
                    }
                }
            }

            // 5. Internal <a href> links for recursive crawl
            doc.select("a[href]").forEach { el ->
                val rawHref = el.attr("href").trim()
                if (rawHref.isEmpty() ||
                    rawHref.startsWith("#") ||
                    rawHref.startsWith("javascript:", ignoreCase = true) ||
                    rawHref.startsWith("mailto:", ignoreCase = true) ||
                    rawHref.startsWith("tel:", ignoreCase = true)
                ) {
                    return@forEach
                }
                val abs = el.absUrl("href")
                if (abs.isBlank()) return@forEach

                val (cleanTarget, fragment) = stripFragment(abs)
                val ext = cleanTarget.substringAfterLast('/', "").substringAfterLast('.', "").lowercase()
                val looksLikeBinary = ext in NON_HTML_EXTENSIONS

                if (!looksLikeBinary && isSameSite(cleanTarget)) {
                    if (!queuedOrVisitedPages.contains(cleanTarget) &&
                        task.depth < config.maxDepth &&
                        (pagesDownloaded + queue.size + 1) < config.maxPages
                    ) {
                        queuedOrVisitedPages.add(cleanTarget)
                        assignPageLocalPath(cleanTarget)
                        queue.add(PageTask(cleanTarget, task.depth + 1))
                    }
                    val targetLocal = urlToLocalPath[cleanTarget]
                    if (targetLocal != null) {
                        val rel = relativePath(currentLocalPath, targetLocal) + (fragment ?: "")
                        el.attr("href", rel)
                    }
                }
            }

            val outHtmlFile = File(outputDir, currentLocalPath)
            outHtmlFile.parentFile?.mkdirs()
            val outHtml = doc.outerHtml()
            outHtmlFile.writeText(outHtml, Charsets.UTF_8)
            totalBytes += outHtml.toByteArray(Charsets.UTF_8).size
            pagesDownloaded++

            onProgress(
                WebsiteCrawlProgress(
                    pagesDownloaded = pagesDownloaded,
                    pagesQueued = queue.size,
                    assetsDownloaded = assetsDownloaded,
                    totalBytes = totalBytes,
                    currentUrl = task.url,
                    errorsCount = errorsCount
                )
            )
        }

        val indexFile = File(outputDir, "index.html")
        val meta = JSONObject().apply {
            put("title", siteTitle)
            put("rootUrl", cleanStartUrl)
            put("downloadedAt", System.currentTimeMillis())
            put("pageCount", pagesDownloaded)
            put("assetCount", assetsDownloaded)
            put("totalBytes", totalBytes)
        }
        File(outputDir, "site_meta.json").writeText(meta.toString(2), Charsets.UTF_8)

        WebsiteCrawlResult(
            siteDir = outputDir,
            indexFile = indexFile,
            title = siteTitle,
            rootUrl = cleanStartUrl,
            pageCount = pagesDownloaded,
            assetCount = assetsDownloaded,
            totalBytes = totalBytes,
            errorsCount = errorsCount
        )
    }

    private fun resolveUrl(baseUrl: String, relativeOrAbs: String): String? {
        return try {
            URI(baseUrl).resolve(relativeOrAbs).toString()
        } catch (_: Exception) {
            null
        }
    }

    private fun guessExtensionFromMime(contentType: String?): String? {
        val mime = contentType?.substringBefore(';')?.trim()?.lowercase() ?: return null
        return when (mime) {
            "text/css" -> "css"
            "application/javascript", "text/javascript", "application/x-javascript" -> "js"
            "image/png" -> "png"
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            "image/svg+xml" -> "svg"
            "image/x-icon", "image/vnd.microsoft.icon" -> "ico"
            "font/woff2" -> "woff2"
            "font/woff" -> "woff"
            "font/ttf" -> "ttf"
            "video/mp4" -> "mp4"
            "audio/mpeg" -> "mp3"
            else -> null
        }
    }
}
