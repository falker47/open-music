package app.openmusic

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * English (`values/`) is the default language and Italian (`values-it/`) must
 * translate every key, in every strings file (strings.xml, strings_about.xml, …).
 */
class LocaleResourcesTest {
    private val res = File("src/main/res")

    /** key -> format placeholders, per quantity for plurals. */
    private fun translatable(folder: String): Map<String, Set<String>> {
        val files = File(res, folder).listFiles { f -> f.extension == "xml" }.orEmpty()
        val keys = mutableMapOf<String, Set<String>>()
        for (file in files.sortedBy { it.name }) {
            val root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(file).documentElement
            val children = root.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                if (node.tagName !in setOf("string", "plurals", "string-array")) continue
                if (node.getAttribute("translatable") == "false") continue
                val name = node.tagName + ":" + node.getAttribute("name")
                check(name !in keys) { "$name defined twice in $folder" }
                keys[name] = placeholders(node)
            }
        }
        return keys
    }

    private fun placeholders(node: Element): Set<String> {
        val pattern = Regex("""%(\d+\$)?[-#+ 0,(]*\d*(\.\d+)?[a-zA-Z]""")
        if (node.tagName != "plurals") return pattern.findAll(node.textContent)
            .map { it.value }.toSet()
        // Quantities differ between languages; the "other" form must use them all.
        val items = node.getElementsByTagName("item")
        return (0 until items.length).map { items.item(it) as Element }
            .filter { it.getAttribute("quantity") == "other" }
            .flatMap { pattern.findAll(it.textContent).map { m -> m.value } }.toSet()
    }

    @Test fun italianTranslatesExactlyTheEnglishKeys() {
        val english = translatable("values")
        val italian = translatable("values-it")
        assertTrue("values/ has no translatable strings", english.isNotEmpty())
        assertEquals("Missing in values-it", emptySet<String>(), english.keys - italian.keys)
        assertEquals("Missing in values (English default)", emptySet<String>(),
            italian.keys - english.keys)
    }

    @Test fun translationsKeepTheSamePlaceholders() {
        val english = translatable("values")
        val italian = translatable("values-it")
        val mismatched = english.filter { (key, args) -> key in italian && italian[key] != args }
            .map { (key, args) -> "$key en=$args it=${italian[key]}" }
        assertEquals(emptyList<String>(), mismatched)
    }

    @Test fun pluralsDefineTheOtherQuantity() {
        for (folder in listOf("values", "values-it")) {
            val files = File(res, folder).listFiles { f -> f.extension == "xml" }.orEmpty()
            for (file in files) {
                val plurals = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                    .parse(file).getElementsByTagName("plurals")
                for (i in 0 until plurals.length) {
                    val node = plurals.item(i) as Element
                    val items = node.getElementsByTagName("item")
                    val quantities = (0 until items.length)
                        .map { (items.item(it) as Element).getAttribute("quantity") }
                    assertTrue("${node.getAttribute("name")} in $folder lacks 'other'",
                        "other" in quantities)
                }
            }
        }
    }

    @Test fun perAppLanguageOffersEnglishAndItalian() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue("android:localeConfig missing",
            manifest.contains("android:localeConfig=\"@xml/locales_config\""))
        val config = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File(res, "xml/locales_config.xml")).getElementsByTagName("locale")
        val locales = (0 until config.length)
            .map { (config.item(it) as Element).getAttribute("android:name") }
        assertEquals(listOf("en", "it"), locales)
    }
}
