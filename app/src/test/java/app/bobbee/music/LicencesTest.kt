package app.bobbee.music

import app.bobbee.music.ui.screens.settings.LicenceBlock
import app.bobbee.music.ui.screens.settings.LicenceTexts
import app.bobbee.music.ui.screens.settings.NOTICES_FILE
import app.bobbee.music.ui.screens.settings.reflow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Keeps the shipped licence notices in step with the build: every library that goes into the app is named in
 * THIRD_PARTY_NOTICES.txt, and every licence text in the folder can be opened from About.
 */
class LicencesTest {
    // Unit tests run from the app module; fall back to the project root in case they're run from there.
    private fun file(path: String): File = File(path).takeIf { it.exists() } ?: File("app/$path")
    private fun root(path: String): File = File("../$path").takeIf { it.exists() } ?: File(path)

    private val licences = file("src/main/assets/licenses")
    private val notices = File(licences, NOTICES_FILE).readText()

    /** Words in a group too general to say anything about which library it is. */
    private val generic = setOf("io", "com", "net", "org", "sh", "dev", "github", "kt", "androidx", "google")

    /** "group:name" for each library the release build includes (`implementation`, not test, debug or KSP). */
    private fun shippedModules(): List<String> {
        val catalog = Regex("""^([\w-]+)\s*=\s*\{\s*module\s*=\s*"([^"]+)"""", RegexOption.MULTILINE)
            .findAll(root("gradle/libs.versions.toml").readText())
            .associate { it.groupValues[1] to it.groupValues[2] }
        val aliases = Regex("""^\s*implementation\(libs\.([\w.]+)\)""", RegexOption.MULTILINE)
            .findAll(file("build.gradle.kts").readText())
            .map { it.groupValues[1].replace('.', '-') }
            .toList()
        assertTrue("No implementation(libs.…) dependencies found; has build.gradle.kts changed shape?", aliases.isNotEmpty())
        // Bobbee+: the fork's own libraries, written out in plus.gradle.
        val plus = Regex("""^\s*plusImplementation\s+'([^:']+:[^:']+)""", RegexOption.MULTILINE)
            .findAll(file("plus.gradle").readText()).map { it.groupValues[1] }.toList()
        assertTrue("No plusImplementation dependencies found; has plus.gradle changed shape?", plus.isNotEmpty())
        return aliases.map { a -> catalog[a] ?: error("libs.$a isn't in gradle/libs.versions.toml") } + plus
    }

    private fun mentioned(word: String) = Regex("""\b${Regex.escape(word)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(notices)

    @Test fun everyShippedLibraryIsInTheNotices() {
        val missing = shippedModules().filterNot { module ->
            val (group, name) = module.split(':')
            val words = (group.split('.', '-') + name).filter { it.length > 1 && it !in generic }
            mentioned(module) || mentioned(group) || words.any(::mentioned)
        }
        assertEquals("Add these to assets/licenses/$NOTICES_FILE (with their licence text if it's a new one)", emptyList<String>(), missing)
    }

    @Test fun everyLicenceTextCanBeOpenedAndIsNamedInTheNotices() {
        val onDisk = licences.list()!!.filter { it.endsWith(".txt") && it != NOTICES_FILE }.toSet()
        assertEquals("Licence texts shown in About should match the files in assets/licenses", onDisk, LicenceTexts.map { it.file }.toSet())
        onDisk.forEach { assertTrue("$it isn't named in $NOTICES_FILE", notices.contains(it)) }
    }

    @Test fun reflowJoinsWrappedLinesAndKeepsHeadingsAndListItems() {
        val text = """
            Title
            =====

            A paragraph wrapped
            over two lines.

            Section   (file.txt)
            ------------------
            - First item that
              carries on here.
            - Second item.

            PREAMBLE
            The goals of the licence.

            THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY
            OF ANY KIND.
        """.trimIndent()
        assertEquals(
            listOf(
                LicenceBlock.Heading("Title"),
                LicenceBlock.Paragraph("A paragraph wrapped over two lines."),
                LicenceBlock.Heading("Section   (file.txt)"),
                LicenceBlock.Bullet("First item that carries on here."),
                LicenceBlock.Bullet("Second item."),
                LicenceBlock.Heading("PREAMBLE"),
                LicenceBlock.Paragraph("The goals of the licence."),
                LicenceBlock.Paragraph("THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND."),
            ),
            reflow(text),
        )
    }

    @Test fun reflowKeepsEveryWordOfTheNotices() {
        val words = { s: String -> s.split(Regex("\\s+")).filter { it.isNotEmpty() && !it.all { c -> c == '=' || c == '-' } } }
        // The "- " list markers and the underlines are layout, not words, so they're left out on both sides.
        val shown = reflow(notices).flatMap { words(it.text) }
        assertEquals(words(notices).sorted(), shown.sorted())
    }
}
