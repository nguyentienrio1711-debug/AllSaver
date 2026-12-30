package com.allsaver.app

import com.allsaver.app.core.SocialPlatform
import com.allsaver.app.core.SocialPlatformDetector
import com.allsaver.app.core.VideoQualityPreset
import com.allsaver.app.core.WebsiteCrawlConfig
import com.allsaver.app.core.WebsiteMirrorEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

class AllSaverIntegrationTest {

    @Test
    fun testSocialPlatformDetectionAndUrlExtraction() {
        val sharedYt = "Xem video này hay lắm https://www.youtube.com/watch?v=jNQXAC9IVRw nha!"
        val extractedYt = SocialPlatformDetector.extractFirstUrl(sharedYt)
        assertEquals("https://www.youtube.com/watch?v=jNQXAC9IVRw", extractedYt)
        assertEquals(SocialPlatform.YOUTUBE, SocialPlatformDetector.detectPlatform(extractedYt!!))

        assertEquals(
            SocialPlatform.TIKTOK,
            SocialPlatformDetector.detectPlatform("https://vt.tiktok.com/ZSNx12345/")
        )
        assertEquals(
            SocialPlatform.FACEBOOK,
            SocialPlatformDetector.detectPlatform("https://www.facebook.com/watch/?v=123456789")
        )
        assertEquals(
            SocialPlatform.INSTAGRAM,
            SocialPlatformDetector.detectPlatform("https://www.instagram.com/reel/C12345/")
        )
        assertEquals(
            SocialPlatform.TWITTER_X,
            SocialPlatformDetector.detectPlatform("https://x.com/user/status/123456")
        )
        assertTrue(VideoQualityPreset.BEST_MP4.formatSelector.isNotBlank())
        assertTrue(VideoQualityPreset.AUDIO_MP3.isAudioOnly)
    }

    @Test
    fun testWebsiteMirrorEngineRealSinglePage(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("allsaver_test_single").toFile()
        try {
            val engine = WebsiteMirrorEngine()
            val result = engine.mirrorWebsite(
                config = WebsiteCrawlConfig(
                    url = "https://example.com",
                    maxPages = 1,
                    maxDepth = 0,
                    includeExternalAssets = true
                ),
                outputDir = tempDir
            )
            assertTrue("index.html should exist", result.indexFile.exists())
            assertTrue("pageCount should be >= 1", result.pageCount >= 1)
            val html = result.indexFile.readText(Charsets.UTF_8)
            assertTrue("HTML should contain Example Domain", html.contains("Example Domain"))
            assertTrue("site_meta.json should exist", File(tempDir, "site_meta.json").exists())

            // Test ZIP export
            val zipFile = File(tempDir.parentFile, "example_export.zip")
            WebsiteMirrorEngine.zipDirectory(tempDir, zipFile)
            assertTrue("ZIP should exist and be non-empty", zipFile.exists() && zipFile.length() > 100)
            ZipFile(zipFile).use { zf ->
                assertTrue("ZIP should contain index.html", zf.getEntry("index.html") != null)
            }
            zipFile.delete()
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testWebsiteMirrorEngineRecursiveMultiPage(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("allsaver_test_multi").toFile()
        try {
            val engine = WebsiteMirrorEngine()
            val result = engine.mirrorWebsite(
                config = WebsiteCrawlConfig(
                    url = "https://quotes.toscrape.com/",
                    maxPages = 5,
                    maxDepth = 2,
                    includeExternalAssets = true
                ),
                outputDir = tempDir
            )
            assertTrue("index.html should exist", result.indexFile.exists())
            assertTrue("Should crawl multiple pages, got ${result.pageCount}", result.pageCount >= 3)
            assertTrue("Should download CSS/assets, got ${result.assetCount}", result.assetCount >= 1)
            val indexHtml = result.indexFile.readText(Charsets.UTF_8)
            assertTrue(
                "Internal links should be rewritten to local pages/",
                indexHtml.contains("pages/")
            )
            assertTrue(
                "CSS links should be rewritten to local assets/css/",
                indexHtml.contains("assets/css/")
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
