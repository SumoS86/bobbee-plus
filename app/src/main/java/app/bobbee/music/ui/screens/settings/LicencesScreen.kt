package app.bobbee.music.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import app.bobbee.music.ui.LocalActions
import app.bobbee.music.ui.Routes
import app.bobbee.music.ui.components.segmentShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A full licence text shipped in assets/licenses, and what in Bobbee it covers. */
internal data class LicenceText(val file: String, val title: String, val covers: String)

/** The full texts, in the order they're listed. Their files sit beside [NOTICES_FILE] in assets/licenses. */
internal val LicenceTexts = listOf(
    LicenceText("GPL-3.0.txt", "GNU General Public License 3.0", "Bobbee itself (version 3 or any later version), and NewPipe Extractor for the YouTube page"),
    LicenceText(
        "Apache-2.0.txt", "Apache License 2.0",
        "AndroidX and Jetpack Compose, Media3, Glance, Room, DataStore, Coil, Okio, Guava, Reorderable, TagLib for Android, nanojson and JSR 305",
    ),
    LicenceText("LGPL-2.1.txt", "GNU LGPL 2.1", "TagLib and jaudiotagger, which read and write tags, and jump3r, which makes MP3 downloads"), // Bobbee+: jump3r
    LicenceText("MIT-materialkolor.txt", "MIT License", "Material Color Utilities, which builds the colours from artwork"),
    LicenceText("MIT-jsoup.txt", "MIT License (jsoup)", "jsoup, which the YouTube page uses to read web pages"),
    LicenceText("BSD-3-Clause-protobuf.txt", "BSD 3-Clause License", "Protocol Buffers, inside DataStore and the YouTube page"),
    LicenceText("BSD-3-Clause-v8.txt", "BSD 3-Clause License (V8)", "The number formatting inside Rhino, from V8"),
    LicenceText("MPL-2.0-rhino.txt", "Mozilla Public License 2.0", "Rhino, the JavaScript engine the YouTube page uses"),
    LicenceText(
        "GPL-2.0-with-classpath-exception-desugar.txt", "GNU GPL 2.0 with the Classpath Exception",
        "Android's library desugaring, which runs newer Java features on older phones",
    ),
    LicenceText("GoogleSansFlex-OFL.txt", "SIL Open Font License 1.1", "Google Sans Flex, the app's font"),
)

internal const val NOTICES_FILE = "THIRD_PARTY_NOTICES.txt"

/** The route that shows one of [LicenceTexts]. */
fun licenceRoute(file: String) = Routes.LicenceText.replace("{file}", file)

/** About › Open-source libraries: the full licence texts, then the notices listing every library and its licence. */
@Composable
fun LicencesScreen() {
    val actions = LocalActions.current
    val notices by rememberLicenceAsset(NOTICES_FILE)
    SettingsScaffold("Open-source libraries") {
        SettingsGroup("Licences", first = true)
        LicenceTexts.forEachIndexed { i, l ->
            LinkRow(i, LicenceTexts.size, null, l.title, l.covers, Icons.Rounded.Description) { actions.go(licenceRoute(l.file)) }
        }
        SettingsFooter("Tap a licence for its full text. Bobbee itself is licensed under the GNU General Public License, version 3 or any later version.")

        SettingsGroup("Notices")
        LicenceCard(notices)
    }
}

/** One licence's full text, as shipped. */
@Composable
fun LicenceTextScreen(file: String) {
    // Only the files that are listed: the route can't be used to open anything else in the app's assets.
    val known = LicenceTexts.firstOrNull { it.file == file }
    val text by rememberLicenceAsset(known?.file)
    SettingsScaffold(known?.title ?: "Licence") {
        if (known == null) SettingsFooter("This licence isn't included.") else LicenceCard(text)
    }
}

@Composable
private fun LicenceCard(text: String?) {
    val cs = MaterialTheme.colorScheme
    Surface(color = cs.surfaceContainer, contentColor = cs.onSurface, shape = segmentShape(0, 1), modifier = Modifier.fillMaxWidth()) {
        if (text != null) {
            SelectionContainer {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    reflow(text).forEach { LicenceBlockText(it) }
                }
            }
        }
    }
}

@Composable
private fun LicenceBlockText(block: LicenceBlock) {
    val cs = MaterialTheme.colorScheme
    val links = TextLinkStyles(SpanStyle(color = cs.primary, textDecoration = TextDecoration.Underline))
    when (block) {
        is LicenceBlock.Heading -> Text(block.text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
        is LicenceBlock.Paragraph -> Text(linkify(block.text, links), style = MaterialTheme.typography.bodyMedium)
        is LicenceBlock.Bullet -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("•", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            Text(linkify(block.text, links), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun rememberLicenceAsset(file: String?) = LocalContext.current.let { context ->
    produceState<String?>(null, file) {
        value = file?.let {
            withContext(Dispatchers.IO) {
                runCatching { context.assets.open("licenses/$it").bufferedReader().use { r -> r.readText() } }.getOrNull()
            }
        }
    }
}

/** A piece of a licence text laid out for a phone screen. */
internal sealed interface LicenceBlock {
    val text: String
    data class Heading(override val text: String) : LicenceBlock
    data class Paragraph(override val text: String) : LicenceBlock
    data class Bullet(override val text: String) : LicenceBlock
}

/**
 * Lays a plain-text licence out for a narrow screen. The files are wrapped at about 80 columns, which a phone would
 * break again mid-line, so the lines of each paragraph are joined. A line underlined with = or - is a heading, as is a
 * short line in capitals that starts a paragraph (like "PREAMBLE"), and a line starting "- " begins a list item. The
 * words are unchanged.
 */
internal fun reflow(raw: String): List<LicenceBlock> {
    val lines = raw.replace("\r\n", "\n").split('\n')
    val out = mutableListOf<LicenceBlock>()
    var current: StringBuilder? = null
    var bullet = false
    fun flush() {
        val t = current?.toString()?.trim().orEmpty()
        if (t.isNotEmpty()) out += if (bullet) LicenceBlock.Bullet(t) else LicenceBlock.Paragraph(t)
        current = null
        bullet = false
    }
    fun isRule(s: String) = s.length >= 3 && s.all { it == '=' || it == '-' }
    // Long all-capital lines are warranty disclaimers, not headings, so only short ones count.
    fun isCapsHeading(s: String) = s.length <= 40 && s.count { it.isLetter() } >= 3 && s.none { it.isLowerCase() }
    var i = 0
    while (i < lines.size) {
        val t = lines[i].trim()
        when {
            t.isEmpty() -> flush()
            isRule(t) -> flush()
            lines.getOrNull(i + 1)?.trim()?.let(::isRule) == true -> {
                flush()
                out += LicenceBlock.Heading(t)
                i++
            }
            current == null && isCapsHeading(t) -> out += LicenceBlock.Heading(t)
            t.startsWith("- ") -> {
                flush()
                current = StringBuilder(t.removePrefix("- "))
                bullet = true
            }
            else -> current = (current ?: StringBuilder()).apply { if (isNotEmpty()) append(' '); append(t) }
        }
        i++
    }
    flush()
    return out
}

private val UrlPattern = Regex("""https?://[^\s)]+""")

/** [text] with its web addresses as links (trailing full stops and commas aren't part of them). */
private fun linkify(text: String, styles: TextLinkStyles): AnnotatedString = buildAnnotatedString {
    var at = 0
    for (m in UrlPattern.findAll(text)) {
        val url = m.value.trimEnd('.', ',', ';')
        append(text, at, m.range.first)
        withLink(LinkAnnotation.Url(url, styles)) { append(url) }
        at = m.range.first + url.length
    }
    append(text, at, text.length)
}
