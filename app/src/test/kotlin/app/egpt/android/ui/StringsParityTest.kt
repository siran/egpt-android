package app.egpt.android.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** Every string of the default (English) file has its Spanish; a missing one would show English to a Spanish phone. */
class StringsParityTest {
    private fun res(dir: String): File {
        // Gradle runs unit tests from the module directory.
        val f = File("src/main/res/$dir/strings.xml")
        return if (f.exists()) f else File("app/src/main/res/$dir/strings.xml")
    }

    private fun keys(file: File): Map<String, List<String>> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val out = LinkedHashMap<String, List<String>>()
        for (tag in listOf("string", "plurals")) {
            val nodes = doc.getElementsByTagName(tag)
            for (i in 0 until nodes.length) {
                val e = nodes.item(i) as Element
                if (e.getAttribute("translatable") == "false") continue
                val items = if (tag == "plurals") {
                    val q = e.getElementsByTagName("item")
                    (0 until q.length).map { (q.item(it) as Element).getAttribute("quantity") }.sorted()
                } else emptyList()
                out[tag + ":" + e.getAttribute("name")] = items
            }
        }
        return out
    }

    @Test fun everyEnglishStringHasItsSpanish() {
        val en = keys(res("values"))
        val es = keys(res("values-es"))
        assertTrue("no strings found", en.size > 50)
        val missing = en.keys - es.keys
        assertTrue("missing in Spanish: $missing", missing.isEmpty())
        val extra = es.keys - en.keys
        assertTrue("only in Spanish: $extra", extra.isEmpty())
    }

    @Test fun spanishPluralsHaveTheSameForms() {
        val en = keys(res("values"))
        val es = keys(res("values-es"))
        for ((k, forms) in en) if (k.startsWith("plurals:")) assertEquals(k, forms, es[k])
    }

    @Test fun formatArgumentsMatch() {
        fun args(file: File): Map<String, List<String>> {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val nodes = doc.getElementsByTagName("string")
            return (0 until nodes.length).associate {
                val e = nodes.item(it) as Element
                e.getAttribute("name") to Regex("%(\\d\\$)?[sd]").findAll(e.textContent).map { m -> m.value }.sorted().toList()
            }
        }
        val en = args(res("values"))
        val es = args(res("values-es"))
        for ((k, a) in en) assertEquals("format arguments of $k", a, es[k])
    }
}
