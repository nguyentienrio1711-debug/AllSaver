package com.allsaver.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.allsaver.app.AllSaverApp
import com.allsaver.app.core.LibraryRepository
import com.allsaver.app.core.SavedMediaItem
import com.allsaver.app.core.SavedWebsiteItem
import com.allsaver.app.core.SocialPlatform
import com.allsaver.app.core.SocialPlatformDetector
import com.allsaver.app.core.VideoDownloadProgress
import com.allsaver.app.core.VideoDownloadResult
import com.allsaver.app.core.VideoDownloaderEngine
import com.allsaver.app.core.VideoMetadata
import com.allsaver.app.core.VideoQualityPreset
import com.allsaver.app.core.WebsiteCrawlConfig
import com.allsaver.app.core.WebsiteCrawlProgress
import com.allsaver.app.core.WebsiteCrawlResult
import com.allsaver.app.core.WebsiteMirrorEngine
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

data class WebTabState(
    val urlInput: String = "",
    val fullSiteMode: Boolean = true,
    val maxPages: Int = 200,
    val maxDepth: Int = 3,
    val includeExternalAssets: Boolean = true,
    val isDownloading: Boolean = false,
    val progress: WebsiteCrawlProgress? = null,
    val lastResult: WebsiteCrawlResult? = null,
    val errorMessage: String? = null
)

data class VideoTabState(
    val urlInput: String = "",
    val detectedPlatform: SocialPlatform = SocialPlatform.OTHER,
    val selectedQuality: VideoQualityPreset = VideoQualityPreset.BEST_MP4,
    val isAnalyzing: Boolean = false,
    val videoInfo: VideoMetadata? = null,
    val isDownloading: Boolean = false,
    val progress: VideoDownloadProgress? = null,
    val lastResult: VideoDownloadResult? = null,
    val isUpdatingEngine: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

data class LibraryTabState(
    val websites: List<SavedWebsiteItem> = emptyList(),
    val mediaFiles: List<SavedMediaItem> = emptyList(),
    val message: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val websiteEngine = WebsiteMirrorEngine()
    private val videoEngine = VideoDownloaderEngine(application)
    private val libraryRepo = LibraryRepository(application)

    private val _selectedTab = MutableStateFlow(0)
    val selectedTab: StateFlow<Int> = _selectedTab.asStateFlow()

    private val _webState = MutableStateFlow(WebTabState())
    val webState: StateFlow<WebTabState> = _webState.asStateFlow()

    private val _videoState = MutableStateFlow(VideoTabState())
    val videoState: StateFlow<VideoTabState> = _videoState.asStateFlow()

    private val _libraryState = MutableStateFlow(LibraryTabState())
    val libraryState: StateFlow<LibraryTabState> = _libraryState.asStateFlow()

    private val _viewingSite = MutableStateFlow<SavedWebsiteItem?>(null)
    val viewingSite: StateFlow<SavedWebsiteItem?> = _viewingSite.asStateFlow()

    private var webJob: Job? = null
    private var videoJob: Job? = null
    private var currentVideoProcessId: String? = null

    init {
        refreshLibrary()
    }

    fun selectTab(index: Int) {
        _selectedTab.value = index
        if (index == 2) {
            refreshLibrary()
        }
    }

    fun handleSharedText(sharedText: String) {
        val url = SocialPlatformDetector.extractFirstUrl(sharedText) ?: return
        val platform = SocialPlatformDetector.detectPlatform(url)
        if (platform != SocialPlatform.OTHER) {
            updateVideoUrl(url)
            _selectedTab.value = 1
        } else {
            updateWebUrl(url)
            _selectedTab.value = 0
        }
    }

    // --- Website Downloader ---
    fun updateWebUrl(url: String) {
        _webState.update { it.copy(urlInput = url, errorMessage = null) }
    }

    fun updateFullSiteMode(fullSite: Boolean) {
        _webState.update { it.copy(fullSiteMode = fullSite) }
    }

    fun updateMaxPages(maxPages: Int) {
        _webState.update { it.copy(maxPages = maxPages) }
    }

    fun updateMaxDepth(maxDepth: Int) {
        _webState.update { it.copy(maxDepth = maxDepth) }
    }

    fun updateIncludeExternalAssets(include: Boolean) {
        _webState.update { it.copy(includeExternalAssets = include) }
    }

    fun startWebsiteDownload() {
        val state = _webState.value
        val rawUrl = state.urlInput.trim()
        if (rawUrl.isEmpty()) {
            _webState.update { it.copy(errorMessage = "Vui lòng nhập đường link trang web") }
            return
        }

        webJob?.cancel()
        webJob = viewModelScope.launch {
            _webState.update {
                it.copy(
                    isDownloading = true,
                    progress = null,
                    lastResult = null,
                    errorMessage = null
                )
            }
            try {
                val siteId = "site_${System.currentTimeMillis()}"
                val outDir = File(libraryRepo.getSitesRootDir(), siteId)
                val config = WebsiteCrawlConfig(
                    url = rawUrl,
                    maxPages = if (state.fullSiteMode) state.maxPages else 1,
                    maxDepth = if (state.fullSiteMode) state.maxDepth else 0,
                    includeExternalAssets = state.includeExternalAssets,
                    sameDomainOnly = true
                )
                val result = websiteEngine.mirrorWebsite(config, outDir) { prog ->
                    _webState.update { it.copy(progress = prog) }
                }
                _webState.update {
                    it.copy(
                        isDownloading = false,
                        lastResult = result
                    )
                }
                refreshLibrary()
            } catch (e: Exception) {
                _webState.update {
                    it.copy(
                        isDownloading = false,
                        errorMessage = "Lỗi tải trang web: ${e.message ?: "Không xác định"}"
                    )
                }
            }
        }
    }

    fun cancelWebsiteDownload() {
        webJob?.cancel()
        webJob = null
        _webState.update { it.copy(isDownloading = false, errorMessage = "Đã hủy tải trang web") }
        refreshLibrary()
    }

    fun openWebsiteOffline(item: SavedWebsiteItem) {
        _viewingSite.value = item
    }

    fun openLastCrawledWebsite() {
        val res = _webState.value.lastResult ?: return
        _viewingSite.value = SavedWebsiteItem(
            id = res.siteDir.name,
            dir = res.siteDir,
            indexFile = res.indexFile,
            title = res.title,
            rootUrl = res.rootUrl,
            pageCount = res.pageCount,
            assetCount = res.assetCount,
            totalBytes = res.totalBytes,
            downloadedAt = System.currentTimeMillis()
        )
    }

    fun closeOfflineViewer() {
        _viewingSite.value = null
    }

    // --- Video Downloader ---
    fun updateVideoUrl(url: String) {
        val extracted = SocialPlatformDetector.extractFirstUrl(url) ?: url
        _videoState.update {
            it.copy(
                urlInput = url,
                detectedPlatform = SocialPlatformDetector.detectPlatform(extracted),
                errorMessage = null,
                statusMessage = null
            )
        }
    }

    fun selectVideoQuality(preset: VideoQualityPreset) {
        _videoState.update { it.copy(selectedQuality = preset) }
    }

    private suspend fun ensureVideoEngineReady(): Boolean {
        val app = getApplication<AllSaverApp>()
        var waited = 0
        while (!app.isEngineReady && app.engineInitError == null && waited < 15_000) {
            delay(200)
            waited += 200
        }
        if (app.engineInitError != null) {
            _videoState.update { it.copy(errorMessage = "Lỗi khởi tạo engine: ${app.engineInitError}") }
            return false
        }
        return app.isEngineReady
    }

    fun analyzeVideo() {
        val rawUrl = _videoState.value.urlInput.trim()
        if (rawUrl.isEmpty()) {
            _videoState.update { it.copy(errorMessage = "Vui lòng nhập đường link video") }
            return
        }
        viewModelScope.launch {
            _videoState.update { it.copy(isAnalyzing = true, videoInfo = null, errorMessage = null, statusMessage = null) }
            if (!ensureVideoEngineReady()) {
                _videoState.update { it.copy(isAnalyzing = false) }
                return@launch
            }
            try {
                val info = videoEngine.fetchVideoInfo(rawUrl)
                _videoState.update { it.copy(isAnalyzing = false, videoInfo = info) }
            } catch (e: Exception) {
                _videoState.update {
                    it.copy(
                        isAnalyzing = false,
                        errorMessage = "Không thể phân tích link: ${e.message ?: "Kiểm tra lại URL"}"
                    )
                }
            }
        }
    }

    fun startVideoDownload() {
        val state = _videoState.value
        val rawUrl = state.urlInput.trim()
        if (rawUrl.isEmpty()) {
            _videoState.update { it.copy(errorMessage = "Vui lòng nhập đường link video") }
            return
        }

        videoJob?.cancel()
        val pid = UUID.randomUUID().toString()
        currentVideoProcessId = pid

        videoJob = viewModelScope.launch {
            _videoState.update {
                it.copy(
                    isDownloading = true,
                    progress = VideoDownloadProgress(0f, 0, "Đang kết nối..."),
                    lastResult = null,
                    errorMessage = null,
                    statusMessage = null
                )
            }
            if (!ensureVideoEngineReady()) {
                _videoState.update { it.copy(isDownloading = false) }
                return@launch
            }
            try {
                val result = videoEngine.downloadVideo(rawUrl, state.selectedQuality, pid) { prog ->
                    _videoState.update { it.copy(progress = prog) }
                }
                _videoState.update {
                    it.copy(
                        isDownloading = false,
                        lastResult = result,
                        statusMessage = "Đã lưu vào: ${result.outputFile.absolutePath}"
                    )
                }
                refreshLibrary()
            } catch (e: Exception) {
                _videoState.update {
                    it.copy(
                        isDownloading = false,
                        errorMessage = "Lỗi tải video: ${e.message ?: "Không xác định"}"
                    )
                }
            } finally {
                currentVideoProcessId = null
            }
        }
    }

    fun cancelVideoDownload() {
        currentVideoProcessId?.let { videoEngine.cancelDownload(it) }
        videoJob?.cancel()
        videoJob = null
        _videoState.update { it.copy(isDownloading = false, statusMessage = "Đã hủy tải video") }
    }

    fun updateYoutubeDlEngine() {
        viewModelScope.launch {
            _videoState.update { it.copy(isUpdatingEngine = true, statusMessage = "Đang kiểm tra cập nhật yt-dlp...", errorMessage = null) }
            if (!ensureVideoEngineReady()) {
                _videoState.update { it.copy(isUpdatingEngine = false) }
                return@launch
            }
            try {
                val status = videoEngine.updateEngine()
                val msg = when (status) {
                    YoutubeDL.UpdateStatus.DONE -> "Đã cập nhật yt-dlp lên phiên bản mới nhất!"
                    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "yt-dlp đang ở phiên bản mới nhất."
                    null -> "Không có phản hồi cập nhật."
                }
                _videoState.update { it.copy(isUpdatingEngine = false, statusMessage = msg) }
            } catch (e: Exception) {
                _videoState.update {
                    it.copy(
                        isUpdatingEngine = false,
                        errorMessage = "Lỗi cập nhật yt-dlp: ${e.message}"
                    )
                }
            }
        }
    }

    // --- Library ---
    fun refreshLibrary() {
        viewModelScope.launch {
            val sites = libraryRepo.listSavedWebsites()
            val media = libraryRepo.listSavedMedia()
            _libraryState.update { it.copy(websites = sites, mediaFiles = media) }
        }
    }

    fun deleteWebsite(item: SavedWebsiteItem) {
        libraryRepo.deleteWebsite(item)
        refreshLibrary()
    }

    fun deleteMedia(item: SavedMediaItem) {
        libraryRepo.deleteMedia(item)
        refreshLibrary()
    }

    fun exportWebsiteZip(item: SavedWebsiteItem, onExported: (File) -> Unit) {
        viewModelScope.launch {
            try {
                val zipFile = libraryRepo.exportWebsiteZip(item)
                _libraryState.update { it.copy(message = "Đã xuất ZIP: ${zipFile.absolutePath}") }
                onExported(zipFile)
            } catch (e: Exception) {
                _libraryState.update { it.copy(message = "Lỗi xuất ZIP: ${e.message}") }
            }
        }
    }

    fun clearLibraryMessage() {
        _libraryState.update { it.copy(message = null) }
    }
}
