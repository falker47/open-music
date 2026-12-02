package app.openmusic

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * English (`values/`) is the default language. Every language folder
 * (`values-it/`, and any later `values-xx/`) must translate every key, in every
 * strings file (strings.xml, strings_about.xml, …), with the same placeholders.
 */
class LocaleResourcesTest {
    private val res = File("src/main/res")
    private val stringTags = setOf("string", "plurals", "string-array")
    private val languageFolder = Regex("""values-([a-z]{2,3})(-r[A-Z]{2})?""")

    private fun xmlFiles(folder: String): List<File> =
        File(res, folder).listFiles { f -> f.extension == "xml" }.orEmpty().sortedBy { it.name }

    private fun elements(file: File): List<Element> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(file).documentElement
        val children = root.childNodes
        return (0 until children.length).mapNotNull { children.item(it) as? Element }
    }

    /** Every values-* folder that defines strings; each must be a language folder. */
    private fun translations(): List<String> {
        val folders = res.listFiles { f -> f.isDirectory && f.name.startsWith("values-") }
            .orEmpty().map { it.name }.sorted()
            .filter { folder -> xmlFiles(folder).any { file ->
                elements(file).any { it.tagName in stringTags } } }
        val other = folders.filterNot { languageFolder.matches(it) }
        assertEquals("Strings outside values/ and language folders", emptyList<String>(), other)
        return folders
    }

    /** key -> format placeholders, per quantity for plurals. */
    private fun translatable(folder: String): Map<String, Set<String>> {
        val keys = mutableMapOf<String, Set<String>>()
        for (file in xmlFiles(folder)) {
            for (node in elements(file)) {
                if (node.tagName !in stringTags) continue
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

    @Test fun everyLanguageTranslatesExactlyTheEnglishKeys() {
        val english = translatable("values")
        assertTrue("values/ has no translatable strings", english.isNotEmpty())
        val folders = translations()
        assertTrue("values-it missing", "values-it" in folders)
        for (folder in folders) {
            val translated = translatable(folder)
            assertEquals("Missing in $folder", emptySet<String>(), english.keys - translated.keys)
            assertEquals("In $folder but not in values (English default)", emptySet<String>(),
                translated.keys - english.keys)
        }
    }

    @Test fun translationsKeepTheSamePlaceholders() {
        val english = translatable("values")
        for (folder in translations()) {
            val translated = translatable(folder)
            val mismatched = english.filter { (key, args) ->
                key in translated && translated[key] != args
            }.map { (key, args) -> "$folder $key en=$args translated=${translated[key]}" }
            assertEquals(emptyList<String>(), mismatched)
        }
    }

    @Test fun placeholdersAreNumbered() {
        // %s/%d without a position cannot be reordered by a translation.
        val bare = Regex("""%[-#+ 0,(]*\d*(\.\d+)?[sdfx]""")
        for (folder in listOf("values") + translations()) {
            val offenders = xmlFiles(folder).flatMap { elements(it) }
                .filter { it.tagName in stringTags && bare.containsMatchIn(it.textContent) }
                .map { folder + ":" + it.getAttribute("name") }
            assertEquals(emptyList<String>(), offenders)
        }
    }

    @Test fun pluralsDefineTheOtherQuantity() {
        for (folder in listOf("values") + translations()) {
            for (file in xmlFiles(folder)) {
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

    @Test fun perAppLanguageOffersExactlyTheTranslatedLanguages() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue("android:localeConfig missing",
            manifest.contains("android:localeConfig=\"@xml/locales_config\""))
        val config = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File(res, "xml/locales_config.xml")).getElementsByTagName("locale")
        val locales = (0 until config.length)
            .map { (config.item(it) as Element).getAttribute("android:name") }
        val languages = listOf("en") +
            translations().map { languageFolder.matchEntire(it)!!.groupValues[1] }
        assertEquals(languages, locales)
    }
}
