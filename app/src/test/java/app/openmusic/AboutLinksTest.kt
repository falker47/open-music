package app.openmusic

import java.io.File
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AboutLinksTest {
    private val url = URI(AboutLinks.PRIVACY_POLICY_URL)

    @Test fun privacyPolicyIsHttpsOnTheProjectPagesSite() {
        assertEquals("https", url.scheme)
        assertEquals("falker47.github.io", url.host)
        assertEquals(-1, url.port)
        assertNull(url.userInfo)
        assertNull(url.query)
        assertNull(url.fragment)
        assertTrue(url.path, url.path.startsWith("/open-music/"))
    }

    // One constant: a second hard-coded copy could drift from the published page.
    // Unit tests run with the app module as working directory.
    @Test fun pagesDomainIsWrittenOnlyInThatConstant() {
        val sources = File("src/main").walkTopDown()
            .filter { it.isFile && it.extension in setOf("kt", "java", "xml") }
            .toList()
        assertTrue("App sources not found from ${File(".").absolutePath}", sources.isNotEmpty())
        val hits = sources.flatMap { file ->
            Regex("""github\.io""").findAll(file.readText()).map { file.name }.toList()
        }
        assertEquals(listOf("AboutLinks.kt"), hits)
    }
}
