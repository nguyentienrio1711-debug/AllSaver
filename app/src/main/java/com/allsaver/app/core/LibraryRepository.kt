package com.allsaver.app.core

import android.content.Context
import android.os.Environment
import org.json.JSONObject
import java.io.File

data class SavedWebsiteItem(
    val id: String,
    val dir: File,
    val indexFile: File,
    val title: String,
    val rootUrl: String,
    val pageCount: Int,
    val assetCount: Int,
    val totalBytes: Long,
    val downloadedAt: Long
)

data class SavedMediaItem(
    val file: File,
    val name: String,
    val isAudio: Boolean,
    val sizeBytes: Long,
    val modifiedAt: Long
)

class LibraryRepository(private val context: Context) {

    fun getSitesRootDir(): File {
        val dir = File(context.filesDir, "sites")
        dir.mkdirs()
        return dir
    }

    fun getExportsDir(): File {
        val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = File(publicDownloads, "AllSaver")
        if (!dir.exists() && !dir.mkdirs()) {
            val fallback = File(context.filesDir, "exports")
            fallback.mkdirs()
            return fallback
        }
        return dir
    }

    fun listSavedWebsites(): List<SavedWebsiteItem> {
        val root = getSitesRootDir()
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val indexFile = File(dir, "index.html")
            if (!indexFile.exists()) return@mapNotNull null
            val metaFile = File(dir, "site_meta.json")
            if (metaFile.exists()) {
                runCatching {
                    val json = JSONObject(metaFile.readText(Charsets.UTF_8))
                    SavedWebsiteItem(
                        id = dir.name,
                        dir = dir,
                        indexFile = indexFile,
                        title = json.optString("title", dir.name),
                        rootUrl = json.optString("rootUrl", ""),
                        pageCount = json.optInt("pageCount", 1),
                        assetCount = json.optInt("assetCount", 0),
                        totalBytes = json.optLong("totalBytes", dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }),
                        downloadedAt = json.optLong("downloadedAt", dir.lastModified())
                    )
                }.getOrNull()
            } else {
                SavedWebsiteItem(
                    id = dir.name,
                    dir = dir,
                    indexFile = indexFile,
                    title = dir.name,
                    rootUrl = "",
                    pageCount = 1,
                    assetCount = 0,
                    totalBytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() },
                    downloadedAt = dir.lastModified()
                )
            }
        }.sortedByDescending { it.downloadedAt }
    }

    fun listSavedMedia(): List<SavedMediaItem> {
        val videoEngine = VideoDownloaderEngine(context)
        val dirs = listOf(
            videoEngine.getOutputDirectory(false),
            videoEngine.getOutputDirectory(true)
        ).distinctBy { it.absolutePath }

        return dirs.flatMap { dir ->
            dir.listFiles()?.filter { it.isFile } ?: emptyList()
        }.map { file ->
            val ext = file.extension.lowercase()
            SavedMediaItem(
                file = file,
                name = file.name,
                isAudio = ext in setOf("mp3", "m4a", "opus", "wav", "ogg"),
                sizeBytes = file.length(),
                modifiedAt = file.lastModified()
            )
        }.sortedByDescending { it.modifiedAt }
    }

    fun deleteWebsite(item: SavedWebsiteItem): Boolean {
        return item.dir.deleteRecursively()
    }

    fun deleteMedia(item: SavedMediaItem): Boolean {
        return item.file.delete()
    }

    fun exportWebsiteZip(item: SavedWebsiteItem): File {
        val safeTitle = WebsiteMirrorEngine.sanitizeName(item.title, 30)
        val zipFile = File(getExportsDir(), "${safeTitle}_${item.id}.zip")
        WebsiteMirrorEngine.zipDirectory(item.dir, zipFile)
        return zipFile
    }
}
