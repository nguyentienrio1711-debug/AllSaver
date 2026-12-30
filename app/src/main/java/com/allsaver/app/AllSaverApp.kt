package com.allsaver.app

import android.app.Application
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AllSaverApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var isEngineReady: Boolean = false
        private set

    @Volatile
    var engineInitError: String? = null
        private set

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            try {
                YoutubeDL.getInstance().init(this@AllSaverApp)
                FFmpeg.getInstance().init(this@AllSaverApp)
                isEngineReady = true
            } catch (e: Exception) {
                engineInitError = e.message ?: "Không thể khởi tạo engine tải video"
            }
        }
    }
}
