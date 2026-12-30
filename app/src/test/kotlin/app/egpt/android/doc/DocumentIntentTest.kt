package app.egpt.android.doc

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.WebView
import app.egpt.android.ui.sealPage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the manifest offers the viewer for, and how closed its web page is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DocumentIntentTest {
    private fun offered(uri: String, type: String, action: String = Intent.ACTION_VIEW): Boolean {
        val intent = Intent(action).setDataAndType(Uri.parse(uri), type)
        return RuntimeEnvironment.getApplication().packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .any { it.activityInfo.name == DocumentActivity::class.java.name }
    }

    private val opaque = "content://mail.example/attachment/12"

    @Test fun textDocuments() {
        val types = listOf(
            "text/plain", "text/html", "text/markdown", "text/csv", "text/xml", "text/x-log", "application/json", "application/xml",
            "application/yaml", "application/x-yaml", "application/javascript", "application/x-sh", "application/toml", "application/x-subrip"
        )
        for (type in types) {
            assertTrue(type, offered(opaque, type))
            assertTrue(type, offered(opaque, type, Intent.ACTION_EDIT))
        }
    }

    @Test fun nothingElse() {
        for (type in listOf("image/png", "application/pdf", "application/zip", "application/octet-stream", "video/mp4", "audio/ogg"))
            assertFalse(type, offered(opaque, type))
        for (uri in listOf("https://example.org/a.txt", "http://example.org/a.md", "file:///sdcard/a.txt"))
            assertFalse(uri, offered(uri, "text/plain"))
        assertFalse(offered("https://example.org/", "text/html"))
    }

    @Test fun untypedFilesByTheirName() {
        val octet = "application/octet-stream"
        for (name in listOf("a.md", "server.log", "a.b.yaml", "film.2024.en.1080.srt", "primary%3ADocuments%2Fnotes.md"))
            assertTrue(name, offered("content://files.example/document/$name", octet))
        for (name in listOf("a.bin", "a.apk", "a.md.zip", "amd", "12"))
            assertFalse(name, offered("content://files.example/document/$name", octet))
    }

    @Test fun thePageRunsAndFetchesNothing() {
        val web = WebView(RuntimeEnvironment.getApplication())
        sealPage(web)
        assertFalse(web.settings.javaScriptEnabled)
        assertTrue(web.settings.blockNetworkLoads)
        assertFalse(web.settings.allowFileAccess)
        assertFalse(web.settings.allowContentAccess)
    }
}
