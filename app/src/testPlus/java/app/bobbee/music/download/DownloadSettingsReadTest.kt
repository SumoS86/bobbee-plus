package app.bobbee.music.download

import androidx.datastore.core.CorruptionException
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** plus.5 vc8: download settings that can't be read never let downloads use mobile data, and come back when they can. */
class DownloadSettingsReadTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun stored(wifiOnly: Boolean, format: String): Preferences = mutablePreferencesOf(
        booleanPreferencesKey("wifi_only") to wifiOnly,
        stringPreferencesKey("format") to format,
    )

    @Test fun settingsThatCantBeReadKeepDownloadsOffMobileData() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val prefs = DownloadSettings.prefsOf(flow<Preferences> { throw IOException("Permission denied") }, scope) { 60_000 }
        val first = withTimeout(5_000) { prefs.first { it.loaded } }
        assertEquals(DownloadSettings.UNREADABLE, first)
        assertTrue(first.wifiOnly)
        scope.cancel()
    }

    @Test fun theSavedSettingsComeBackOnceTheFileCanBeReadAgain() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val tries = AtomicInteger()
        val data = flow {
            if (tries.incrementAndGet() <= 2) throw IOException("Permission denied")
            emit(stored(wifiOnly = false, format = "OPUS"))
        }
        val seen = CopyOnWriteArrayList<DownloadPrefs>()
        val prefs = DownloadSettings.prefsOf(data, scope) { 10 }
        val back = withTimeout(5_000) { prefs.first { seen += it; it.format == DownloadFormat.OPUS } }
        assertFalse(back.wifiOnly)
        assertEquals(3, tries.get())
        // Before that, nothing loaded said mobile data was fine.
        assertTrue(seen.filter { it.loaded && it.format != DownloadFormat.OPUS }.all { it.wifiOnly })
        scope.cancel()
    }

    @Test fun aReadErrorAfterAGoodReadKeepsWhatWasRead() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val tries = AtomicInteger()
        val data = flow {
            val n = tries.incrementAndGet()
            emit(stored(wifiOnly = false, format = "OPUS"))
            if (n == 1) throw IOException("gone for a moment")
        }
        val prefs = DownloadSettings.prefsOf(data, scope) { 10 }
        withTimeout(5_000) { while (tries.get() < 2) kotlinx.coroutines.delay(5) }
        assertEquals(DownloadFormat.OPUS, prefs.value.format)
        assertFalse("not the unreadable stand-in", prefs.value == DownloadSettings.UNREADABLE)
        scope.cancel()
    }

    @Test fun readingAgainBacksOffToAMinute() {
        assertEquals(1_000L, DownloadSettings.backoffMs(0))
        assertEquals(2_000L, DownloadSettings.backoffMs(1))
        assertEquals(32_000L, DownloadSettings.backoffMs(5))
        assertEquals(60_000L, DownloadSettings.backoffMs(6))
        assertEquals(60_000L, DownloadSettings.backoffMs(500))
    }

    @Test fun onlyBadBytesCountAsCorrupt() {
        // DataStore 1.3.0 wraps the parser's (shaded, not on the test classpath) InvalidProtocolBufferException, which
        // carries the stream's IOException as its cause when the read itself failed. In the release build R8 renames
        // it (to u92 in vc8's mapping), so the stand-ins have names the check can't know.
        val bad = RenamedParserException("Protocol message had invalid UTF-8.")
        val badWireType = RenamedWireTypeException("Protocol message tag had invalid wire type.")
        val io = RenamedParserException("I/O error", IOException("EIO"))
        assertFalse(DownloadSettings.ioFailure(CorruptionException("Unable to parse preferences proto.", bad)))
        assertFalse(DownloadSettings.ioFailure(CorruptionException("Unable to parse preferences proto.", badWireType)))
        assertTrue(DownloadSettings.ioFailure(CorruptionException("Unable to parse preferences proto.", io)))
        assertTrue(DownloadSettings.ioFailure(CorruptionException("wrapped", RuntimeException(IOException("EIO")))))
        assertTrue(DownloadSettings.ioFailure(CorruptionException("a plain I/O error", IOException("EIO"))))
        assertTrue(DownloadSettings.ioFailure(CorruptionException("a plain I/O error", java.io.FileNotFoundException("gone"))))
        assertFalse(DownloadSettings.ioFailure(CorruptionException("no cause")))
        // As DataStore 1.3.0 reports them: one CorruptionException inside another.
        assertFalse(DownloadSettings.ioFailure(CorruptionException("Corruption in file", CorruptionException("Unable to parse preferences proto.", bad))))
        assertTrue(DownloadSettings.ioFailure(CorruptionException("Corruption in file", CorruptionException("Unable to parse preferences proto.", io))))
    }

    /**
     * A real store: a file of bad bytes is started afresh, with "Only on Wi-Fi" on; a file that can't be opened is left
     * as it is.
     */
    @Test fun aRealStoreReplacesBadBytesButNotAFileItCantOpen() = runBlocking {
        val garbage = tmp.newFile("bad.preferences_pb").apply { writeBytes(byteArrayOf(0x0a, 0x7f, 0x01, 0x02, 0x03)) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = PreferenceDataStoreFactory.create(corruptionHandler = DownloadSettings.corruptionHandler(), scope = scope) { garbage }
        val afresh = DownloadSettings.read(withTimeout(5_000) { store.data.first() })
        assertEquals(DownloadSettings.UNREADABLE, afresh)
        assertTrue(afresh.wifiOnly)
        scope.cancel()

        val good = tmp.newFile("good.preferences_pb")
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val writer = PreferenceDataStoreFactory.create(scope = scope2) { good }
        writer.updateData { stored(wifiOnly = true, format = "OPUS") }
        scope2.cancel()
        val bytes = good.readBytes()
        assertTrue(good.setReadable(false, false))
        try {
            val scope3 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val reader = PreferenceDataStoreFactory.create(corruptionHandler = DownloadSettings.corruptionHandler(), scope = scope3) { good }
            val failed = runCatching { withTimeout(5_000) { reader.data.first() } }.exceptionOrNull()
            assertTrue("reading an unopenable file fails: $failed", failed is IOException)
            scope3.cancel()
        } finally {
            good.setReadable(true, false)
        }
        assertArrayEquals("the good file is kept", bytes, good.readBytes())
    }

    /**
     * vc9: a bad wire type inside a map entry's value. Protobuf reports it as a parse error (an IOException) with
     * another parse error as its cause, which isn't an I/O error: the file is started afresh. A real store and file.
     */
    @Test fun aBadWireTypeInsideAMapEntryIsBadBytes() = runBlocking {
        val file = tmp.newFile("mapwire.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        PreferenceDataStoreFactory.create(scope = scope) { file }.updateData {
            mutablePreferencesOf(
                booleanPreferencesKey("wifi_only") to false,
                stringPreferencesKey("format") to "OPUS",
                intPreferencesKey("mp3_kbps") to 320,
            )
        }
        scope.cancel()
        // The entry is: key (0x0a, 8, "mp3_kbps"), then the value (0x12, length, 0x18 = an int, as a varint).
        val bytes = file.readBytes()
        val key = "mp3_kbps".toByteArray()
        val at = (0..bytes.size - key.size).first { i -> key.indices.all { bytes[i + it] == key[it] } }
        assertEquals(0x12.toByte(), bytes[at + key.size])
        assertEquals(0x18.toByte(), bytes[at + key.size + 2])
        bytes[at + key.size + 2] = 0xff.toByte()
        file.writeBytes(bytes)

        // What DataStore reports for it: parse errors nested in parse errors, no java.io error among them.
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var seen: Throwable? = null
        val probe = PreferenceDataStoreFactory.create(
            corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler { seen = it; mutablePreferencesOf() },
            scope = scope1,
        ) { tmp.newFile("probe.preferences_pb").apply { writeBytes(bytes) } }
        withTimeout(5_000) { probe.data.first() }
        scope1.cancel()
        val chain = generateSequence(seen) { it.cause }.toList()
        val parseErrors = chain.filter { it is IOException && it !is CorruptionException && !it.javaClass.name.startsWith("java.") }
        assertTrue("a parse error with a parse error as its cause: $chain", parseErrors.size >= 2)
        assertFalse(DownloadSettings.ioFailure(seen!!))

        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = PreferenceDataStoreFactory.create(corruptionHandler = DownloadSettings.corruptionHandler(), scope = scope2) { file }
        val afresh = DownloadSettings.read(withTimeout(5_000) { store.data.first() })
        assertEquals(DownloadSettings.UNREADABLE, afresh)
        assertTrue(afresh.wifiOnly)
        // And it can be saved again.
        store.updateData { it.toMutablePreferences().apply { this[stringPreferencesKey("format")] = "OPUS" } }
        assertEquals(DownloadFormat.OPUS, DownloadSettings.read(store.data.first()).format)
        scope2.cancel()
    }
}

/** Stands in for protobuf's InvalidProtocolBufferException (an IOException) as R8 leaves it: renamed. */
private open class RenamedParserException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Stands in for its InvalidWireTypeException subclass. */
private class RenamedWireTypeException(message: String) : RenamedParserException(message)
