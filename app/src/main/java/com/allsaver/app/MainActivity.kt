package com.allsaver.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.allsaver.app.core.SocialPlatformDetector
import com.allsaver.app.core.VideoQualityPreset
import com.allsaver.app.ui.LibraryTabState
import com.allsaver.app.ui.MainViewModel
import com.allsaver.app.ui.OfflineWebViewerDialog
import com.allsaver.app.ui.VideoTabState
import com.allsaver.app.ui.WebTabState
import com.allsaver.app.ui.theme.AllSaverTheme
import java.io.File

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Best-effort for Android <= 9 */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestLegacyStoragePermissionIfNeeded()
        handleIncomingIntent(intent)

        setContent {
            AllSaverTheme {
                AllSaverRoot(
                    viewModel = viewModel,
                    onOpenFile = ::openFileWithSystem,
                    onOpenContentUri = ::openUriWithSystem,
                    onShareFile = ::shareFileWithSystem
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { shared ->
                viewModel.handleSharedText(shared)
            }
        }
    }

    private fun requestLegacyStoragePermissionIfNeeded() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }

    private fun openUriWithSystem(uri: android.net.Uri, mime: String) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(intent, "Mở bằng")) }
    }

    private fun openFileWithSystem(file: File) {
        val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
        val ext = file.extension.lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(intent, "Mở bằng")) }
    }

    private fun shareFileWithSystem(file: File) {
        val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
        val ext = file.extension.lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(intent, "Chia sẻ file")) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AllSaverRoot(
    viewModel: MainViewModel,
    onOpenFile: (File) -> Unit,
    onOpenContentUri: (android.net.Uri, String) -> Unit,
    onShareFile: (File) -> Unit
) {
    val selectedTab by viewModel.selectedTab.collectAsState()
    val webState by viewModel.webState.collectAsState()
    val videoState by viewModel.videoState.collectAsState()
    val libraryState by viewModel.libraryState.collectAsState()
    val viewingSite by viewModel.viewingSite.collectAsState()

    viewingSite?.let { site ->
        OfflineWebViewerDialog(
            site = site,
            onDismiss = { viewModel.closeOfflineViewer() }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("AllSaver", fontWeight = FontWeight.Bold)
                        Text(
                            text = when (selectedTab) {
                                0 -> "Tải toàn bộ trang web Offline"
                                1 -> "Tải Video YouTube, TikTok, Facebook..."
                                else -> "Thư viện đã tải"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    if (selectedTab == 1) {
                        IconButton(
                            onClick = { viewModel.updateYoutubeDlEngine() },
                            enabled = !videoState.isUpdatingEngine
                        ) {
                            if (videoState.isUpdatingEngine) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(Icons.Default.Refresh, contentDescription = "Cập nhật yt-dlp")
                            }
                        }
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { viewModel.selectTab(0) },
                    icon = { Icon(Icons.Default.Language, contentDescription = null) },
                    label = { Text("Tải Web") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { viewModel.selectTab(1) },
                    icon = { Icon(Icons.Default.Videocam, contentDescription = null) },
                    label = { Text("Tải Video") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { viewModel.selectTab(2) },
                    icon = { Icon(Icons.Default.VideoLibrary, contentDescription = null) },
                    label = { Text("Thư viện") }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> WebsiteDownloaderTab(
                    state = webState,
                    onUrlChange = viewModel::updateWebUrl,
                    onFullSiteModeChange = viewModel::updateFullSiteMode,
                    onMaxPagesChange = viewModel::updateMaxPages,
                    onMaxDepthChange = viewModel::updateMaxDepth,
                    onIncludeExternalChange = viewModel::updateIncludeExternalAssets,
                    onStart = viewModel::startWebsiteDownload,
                    onCancel = viewModel::cancelWebsiteDownload,
                    onOpenOffline = viewModel::openLastCrawledWebsite
                )
                1 -> VideoDownloaderTab(
                    state = videoState,
                    onUrlChange = viewModel::updateVideoUrl,
                    onSelectQuality = viewModel::selectVideoQuality,
                    onAnalyze = viewModel::analyzeVideo,
                    onDownload = viewModel::startVideoDownload,
                    onCancel = viewModel::cancelVideoDownload,
                    onOpenFile = onOpenFile,
                    onOpenContentUri = onOpenContentUri
                )
                2 -> LibraryTab(
                    state = libraryState,
                    onOpenSite = viewModel::openWebsiteOffline,
                    onExportSiteZip = { item ->
                        viewModel.exportWebsiteZip(item) { zip -> onShareFile(zip) }
                    },
                    onDeleteSite = viewModel::deleteWebsite,
                    onOpenMedia = { onOpenFile(it.file) },
                    onShareMedia = { onShareFile(it.file) },
                    onDeleteMedia = viewModel::deleteMedia,
                    onRefresh = viewModel::refreshLibrary
                )
            }
        }
    }
}

@Composable
fun WebsiteDownloaderTab(
    state: WebTabState,
    onUrlChange: (String) -> Unit,
    onFullSiteModeChange: (Boolean) -> Unit,
    onMaxPagesChange: (Int) -> Unit,
    onMaxDepthChange: (Int) -> Unit,
    onIncludeExternalChange: (Boolean) -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onOpenOffline: () -> Unit
) {
    val clipboard = LocalClipboardManager.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedTextField(
            value = state.urlInput,
            onValueChange = onUrlChange,
            label = { Text("Nhập link trang web bất kỳ") },
            placeholder = { Text("https://example.com") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            trailingIcon = {
                IconButton(onClick = {
                    clipboard.getText()?.text?.let { onUrlChange(it) }
                }) {
                    Icon(Icons.Default.ContentPaste, contentDescription = "Dán link")
                }
            }
        )

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Tải toàn bộ trang web (Đệ quy)", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Tự động quét tất cả trang con, HTML, CSS, JS, ảnh, font",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(checked = state.fullSiteMode, onCheckedChange = onFullSiteModeChange)
                }

                if (state.fullSiteMode) {
                    Text("Giới hạn số trang:", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(50, 200, 500, 2000).forEach { count ->
                            FilterChip(
                                selected = state.maxPages == count,
                                onClick = { onMaxPagesChange(count) },
                                label = { Text("$count trang") }
                            )
                        }
                    }

                    Text("Độ sâu liên kết (Depth):", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(1 to "1 tầng", 3 to "3 tầng", 5 to "5 tầng", 10 to "Toàn bộ").forEach { (d, label) ->
                            FilterChip(
                                selected = state.maxDepth == d,
                                onClick = { onMaxDepthChange(d) },
                                label = { Text(label) }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Tải cả tài nguyên CDN bên ngoài", fontWeight = FontWeight.Medium)
                        Text(
                            "Giữ nguyên giao diện đẹp khi xem không có mạng",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(checked = state.includeExternalAssets, onCheckedChange = onIncludeExternalChange)
                }
            }
        }

        if (state.isDownloading) {
            Button(
                onClick = onCancel,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Dừng tải")
            }
        } else {
            Button(
                onClick = onStart,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Download, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Tải toàn bộ trang web")
            }
        }

        state.progress?.let { p ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state.isDownloading) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Text(
                        "Đã tải: ${p.pagesDownloaded} trang • ${p.assetsDownloaded} tài nguyên (${SocialPlatformDetector.formatBytes(p.totalBytes)})",
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Đang xử lý: ${p.currentUrl}",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (p.pagesQueued > 0) {
                        Text("Hàng đợi: ${p.pagesQueued} trang", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        state.errorMessage?.let { err ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = err,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        state.lastResult?.let { res ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Hoàn tất: ${res.title}", fontWeight = FontWeight.Bold)
                    Text(
                        "Tổng cộng ${res.pageCount} trang, ${res.assetCount} tài nguyên (${SocialPlatformDetector.formatBytes(res.totalBytes)})",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(onClick = onOpenOffline, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.OpenInBrowser, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Mở xem Offline ngay")
                    }
                }
            }
        }
    }
}

@Composable
fun VideoDownloaderTab(
    state: VideoTabState,
    onUrlChange: (String) -> Unit,
    onSelectQuality: (VideoQualityPreset) -> Unit,
    onAnalyze: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onOpenFile: (File) -> Unit,
    onOpenContentUri: (android.net.Uri, String) -> Unit
) {
    val clipboard = LocalClipboardManager.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedTextField(
            value = state.urlInput,
            onValueChange = onUrlChange,
            label = { Text("Link video YouTube, Facebook, TikTok, IG, X...") },
            placeholder = { Text("https://youtu.be/... hoặc https://vt.tiktok.com/...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            trailingIcon = {
                IconButton(onClick = {
                    clipboard.getText()?.text?.let { onUrlChange(it) }
                }) {
                    Icon(Icons.Default.ContentPaste, contentDescription = "Dán link")
                }
            }
        )

        if (state.urlInput.isNotBlank()) {
            AssistChip(
                onClick = {},
                label = { Text("Nền tảng: ${state.detectedPlatform.displayName}") }
            )
        }

        Text("Chọn chất lượng:", style = MaterialTheme.typography.labelLarge)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            VideoQualityPreset.entries.forEach { preset ->
                FilterChip(
                    selected = state.selectedQuality == preset,
                    onClick = { onSelectQuality(preset) },
                    label = { Text(preset.label) }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onAnalyze,
                enabled = !state.isAnalyzing && !state.isDownloading,
                modifier = Modifier.weight(1f)
            ) {
                if (state.isAnalyzing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                }
                Text("Phân tích")
            }

            if (state.isDownloading) {
                Button(
                    onClick = onCancel,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Hủy tải")
                }
            } else {
                Button(
                    onClick = onDownload,
                    enabled = !state.isAnalyzing,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Download, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Tải xuống")
                }
            }
        }

        state.videoInfo?.let { info ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(info.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${info.platform.displayName} • ${info.uploader} • ${SocialPlatformDetector.formatDuration(info.durationSeconds)}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        state.progress?.takeIf { state.isDownloading }?.let { prog ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (prog.progressPercent > 0f) {
                        LinearProgressIndicator(
                            progress = { prog.progressPercent / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Text(
                        "Tiến độ: ${"%.1f".format(prog.progressPercent)}% (Còn ~${prog.etaSeconds}s)",
                        fontWeight = FontWeight.SemiBold
                    )
                    if (prog.statusLine.isNotBlank()) {
                        Text(prog.statusLine, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    }
                }
            }
        }

        state.statusMessage?.let { msg ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(msg, modifier = Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall)
            }
        }

        state.errorMessage?.let { err ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = err,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        state.lastResult?.let { res ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Tải thành công!", fontWeight = FontWeight.Bold)
                    Text(
                        "${res.displayPath} (${SocialPlatformDetector.formatBytes(res.sizeBytes)})",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(
                        onClick = {
                            if (res.contentUri != null) {
                                val mime = if (res.displayPath.endsWith(".mp3", ignoreCase = true)) "audio/mpeg" else "video/mp4"
                                onOpenContentUri(res.contentUri, mime)
                            } else if (res.outputFile != null) {
                                onOpenFile(res.outputFile)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Mở / Phát ngay")
                    }
                }
            }
        }
    }
}

@Composable
fun LibraryTab(
    state: LibraryTabState,
    onOpenSite: (com.allsaver.app.core.SavedWebsiteItem) -> Unit,
    onExportSiteZip: (com.allsaver.app.core.SavedWebsiteItem) -> Unit,
    onDeleteSite: (com.allsaver.app.core.SavedWebsiteItem) -> Unit,
    onOpenMedia: (com.allsaver.app.core.SavedMediaItem) -> Unit,
    onShareMedia: (com.allsaver.app.core.SavedMediaItem) -> Unit,
    onDeleteMedia: (com.allsaver.app.core.SavedMediaItem) -> Unit,
    onRefresh: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Trang web Offline (${state.websites.size})", fontWeight = FontWeight.Bold)
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, contentDescription = "Làm mới")
                }
            }
        }

        if (state.websites.isEmpty()) {
            item {
                Text(
                    "Chưa có trang web nào được lưu.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(state.websites, key = { it.id }) { site ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(site.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${site.pageCount} trang • ${site.assetCount} tài nguyên • ${SocialPlatformDetector.formatBytes(site.totalBytes)}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onOpenSite(site) }, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Xem")
                            }
                            OutlinedButton(onClick = { onExportSiteZip(site) }) {
                                Icon(Icons.Default.FolderZip, contentDescription = "Xuất ZIP", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { onDeleteSite(site) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Xóa")
                            }
                        }
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(8.dp))
            Text("Video & Nhạc đã tải (${state.mediaFiles.size})", fontWeight = FontWeight.Bold)
        }

        if (state.mediaFiles.isEmpty()) {
            item {
                Text(
                    "Chưa có video/nhạc nào được tải.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(state.mediaFiles, key = { it.file.absolutePath }) { media ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (media.isAudio) Icons.Default.AudioFile else Icons.Default.Videocam,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(media.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(SocialPlatformDetector.formatBytes(media.sizeBytes), style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = { onOpenMedia(media) }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Phát")
                        }
                        IconButton(onClick = { onShareMedia(media) }) {
                            Icon(Icons.Default.Share, contentDescription = "Chia sẻ")
                        }
                        IconButton(onClick = { onDeleteMedia(media) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Xóa")
                        }
                    }
                }
            }
        }
    }
}
