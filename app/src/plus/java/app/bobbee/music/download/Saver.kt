package app.bobbee.music.download

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import android.text.Html
import app.bobbee.music.data.SongCopies
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.images.ArtworkFactory
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest
import org.schabi.newpipe.extractor.MediaFormat as NpFormat

/** YouTube has no stream of [format] for a song (old uploads may have only M4A). */
class NoStream(val format: DownloadFormat) : IOException("YouTube has no ${format.label} audio for this one") {
    /** The other format YouTube sends as it is, to offer instead. */
    val instead: DownloadFormat get() = if (format == DownloadFormat.OPUS) DownloadFormat.M4A else DownloadFormat.OPUS
}

/** How a download ended. */
sealed interface Outcome {
    val tags: Tags
    data class Saved(override val tags: Tags, val path: String, val uri: Uri, val lyrics: String?) : Outcome
    /** Already there ([found] says how), at [path]: nothing was saved. */
    data class Skipped(override val tags: Tags, val path: String, val found: Found) : Outcome
    /** Copied into a playlist's folder, at [path], from the file already there at [from] ([found] says whose). */
    data class Copied(override val tags: Tags, val path: String, val uri: Uri, val from: String, val found: Found) : Outcome
}

/**
 * One song from YouTube to a tagged file in Music/<Album artist>/<Album>/ or in a playlist's own folder,
 * Music/<Playlist>/: find the details, download the stream, put it in a proper file (M4A, Opus) or convert it (MP3,
 * FLAC), add tags, a square cover and lyrics, and hand it to MediaStore so it's in the library. A song that's already
 * there is skipped, or for a playlist's folder copied in from the file there is; a file Bobbee+ didn't make is only
 * ever read.
 */
class Saver(
    private val context: Context,
    private val dao: DownloadDao,
    private val userAgent: String,
    /**
     * Whether downloads may use the network there is now ("Only on Wi-Fi"). When they mayn't, the song stops and waits
     * ([Paused]) rather than going on over mobile data.
     */
    private val allowed: () -> Boolean = { true },
    /** The files on the phone about this long (within [Match.SLACK_MS]), to find songs already there ([Plus.filesNear]). */
    private val filesNear: (lengthMs: Long) -> List<LibraryFile>,
) {
    /** A file Bobbee found on the phone, as matching sees it, and its MediaStore address (to copy from). */
    class LibraryFile(val file: Match.File, val uri: Uri)

    /**
     * Saves [job]'s song where its [group] says. [published] hears of the file as soon as it's in the library, before
     * this returns: a cancel that comes then can't undo it, and the caller should count the job done.
     */
    suspend fun save(job: JobEntity, group: GroupEntity?, withLyrics: Boolean, published: (Outcome) -> Unit, stage: (JobState, Float?) -> Unit): Outcome {
        val format = job.as_.format
        val intoFolder = group?.folder?.takeIf { Meta.underMusic(it) }
        // Bobbee+'s own files of this video that are still there.
        val mine = mine(job.videoId)
        val album = job.albumName?.let { AlbumRef(it, job.albumArtist, job.trackNo ?: 0, job.trackTotal ?: 0) }
        if (!job.again) {
            // What Bobbee+'s records answer, before asking YouTube anything (a playlist downloaded again is quick). The
            // song's name is the listing's, cleaned up as its tags would be.
            val known = Meta.resolve(job.title, job.artist, "", null, album)
            if (intoFolder != null) mine.firstOrNull { it.folder.equals(intoFolder, ignoreCase = true) }?.let { return Outcome.Skipped(known, it.path, Found.OwnFolder) }
            // The first copy Bobbee+ made (by artist and album, usually), not one copied into a playlist's folder since.
            else mine.minByOrNull { it.at }?.let { return Outcome.Skipped(known, it.path, Found.Own) }
        }

        if (!allowed()) throw Paused()
        val info = try {
            Sources.info(job.videoId)
        } catch (e: Exception) {
            // Wi-Fi went while YouTube was being asked: wait for it rather than fail.
            if (e !is kotlinx.coroutines.CancellationException && !allowed()) throw Paused()
            throw e
        }
        val tags = Meta.resolve(
            info.name, info.uploaderName.orEmpty(), info.description.plainText(),
            info.uploadDate?.offsetDateTime()?.toLocalDate()?.toString(), album,
        )
        val folder = intoFolder ?: Meta.folder(tags)
        val lengthMs = if (info.duration > 0) info.duration * 1000 else job.durationMs
        if (!job.again) {
            val near = filesNear(lengthMs)
            val files = near.map { it.file }
            if (intoFolder != null) {
                Match.find(files.filter { relativeFolder(it.path).equals(intoFolder, ignoreCase = true) }, tags.title, tags.artist, lengthMs)
                    ?.let { return Outcome.Skipped(tags, it.path, Found.Folder) }
                // Already in the library elsewhere: copied in from that file, not downloaded again.
                val own = mine.firstOrNull { it.format == format.name } ?: mine.firstOrNull()
                val from = own?.let { Source(it.path, Uri.parse(it.uri), Found.Own) }
                    ?: Match.find(files, tags.title, tags.artist, lengthMs)?.let { f ->
                        // The library's id for it, if that's still this file; else looked up again; else downloaded.
                        LibraryCopy.address(f.path, near.first { it.file === f }.uri, ::pathOf, ::uriOfPath)?.let { Source(f.path, it, Found.Library) }
                    }
                if (from != null) return copyIn(from, intoFolder, number(job, group, intoFolder), tags, info.name, job.videoId, published)
            } else {
                Match.find(files, tags.title, tags.artist, lengthMs)?.let { return Outcome.Skipped(tags, it.path, Found.Library) }
            }
        }

        val stream = pickStream(info, format)
        val work = work(context).apply { mkdirs() }
        val raw = File(work, "${job.id}.raw")
        val out = File(work, "${job.id}.${format.ext}")
        try {
            // Everything is done to a copy in the cache first; the library is only touched once it's ready.
            stage(JobState.Downloading, 0f)
            fetch(stream.content, raw, stream.itagItem?.contentLength ?: -1) { stage(JobState.Downloading, it) }
            val scope = currentCoroutineContext()
            when (format) {
                DownloadFormat.M4A, DownloadFormat.OPUS -> remux(raw, out, format)
                DownloadFormat.MP3 -> {
                    stage(JobState.Converting, 0f)
                    var last = -1f
                    Transcode.toMp3(raw, out, job.mp3Kbps, { scope.isActive }) { p -> if (p - last >= 0.01f) { last = p; stage(JobState.Converting, p) } }
                }
                DownloadFormat.FLAC -> {
                    stage(JobState.Converting, 0f)
                    var last = -1f
                    Transcode.toFlac(raw, out, { scope.isActive }) { p -> if (p - last >= 0.01f) { last = p; stage(JobState.Converting, p) } }
                }
            }
            currentCoroutineContext().ensureActive()
            raw.delete()
            val art = Cover.fetch(info.thumbnails.sortedByDescending { it.width }.map { it.url })
            val lyrics = if (!withLyrics) null else runCatching {
                LyricsClient(userAgent).find(tags.artists.first(), tags.title, tags.album, info.duration.takeIf { it > 0 })
            }.getOrNull()
            // Wi-Fi went while the cover or lyrics were coming: the song waits for it, rather than being saved without them.
            if (!allowed()) throw Paused()
            writeTags(out, format, tags, art, lyrics?.takeUnless { it.instrumental }?.text)
            currentCoroutineContext().ensureActive()
            val names = if (intoFolder != null) Meta.playlistFileNames(number(job, group, intoFolder), tags, info.name, format.ext)
            else Meta.fileNames(tags, info.name, format.ext)
            // "Download again" replaces Bobbee+'s own copy in this format in this folder, and any copy of it left by an
            // earlier try that was stopped part way (one of this song's own names there); anything else stays.
            val replacing = if (!job.again) emptyList() else {
                val here = mine.filter { it.format == format.name && it.folder.equals(folder, ignoreCase = true) }
                val own = names.mapTo(HashSet()) { it.lowercase() }
                (listOfNotNull(here.minByOrNull { it.at }) + here.filter { it.path.substringAfterLast('/').lowercase() in own }).distinct()
            }
            var saved: Outcome.Saved? = null
            publish({ out.inputStream() }, folder, names, format.mime, format.name, job.videoId, replacing) { uri, path ->
                saved = Outcome.Saved(tags, path, uri, lyrics?.kind).also(published)
            }
            return saved!!
        } finally {
            raw.delete()
            out.delete()
        }
    }

    /** A file already there, to copy into a playlist's folder. */
    private class Source(val path: String, val uri: Uri, val found: Found)

    /** The number a song's file name starts with in a playlist's folder: its place in the set, or after the last there. */
    private fun number(job: JobEntity, group: GroupEntity?, folder: String): Int =
        if (group?.isSet == true) job.place + 1 else Meta.nextNumber(namesIn(folder))

    /**
     * Copies [from] (a song already in the library) into [folder] as the playlist names it. Only read: the file it
     * comes from stays exactly as it was. The copy is Bobbee+'s, so it's recorded like a download.
     */
    private suspend fun copyIn(from: Source, folder: String, number: Int, tags: Tags, videoTitle: String, videoId: String, published: (Outcome) -> Unit): Outcome.Copied {
        val ext = from.path.substringAfterLast('.', "").lowercase().ifEmpty { "m4a" }
        val mime = runCatching {
            context.contentResolver.query(from.uri, arrayOf(MediaStore.MediaColumns.MIME_TYPE), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: DownloadFormat.entries.firstOrNull { it.ext == ext }?.mime ?: "audio/*"
        val kind = when (ext) { "m4a", "mp4", "aac" -> DownloadFormat.M4A.name; "opus", "ogg" -> DownloadFormat.OPUS.name; "mp3" -> DownloadFormat.MP3.name; "flac" -> DownloadFormat.FLAC.name; else -> ext.uppercase() }
        var copied: Outcome.Copied? = null
        publish({ context.contentResolver.openInputStream(from.uri) ?: throw IOException("Couldn't read ${from.path.substringAfterLast('/')}") },
            folder, Meta.playlistFileNames(number, tags, videoTitle, ext), mime, kind, videoId, replacing = emptyList()) { uri, path ->
            copied = Outcome.Copied(tags, path, uri, from.path, from.found).also(published)
        }
        return copied!!
    }

    private fun Description?.plainText(): String {
        val d = this ?: return ""
        return if (d.type() == Description.Type.HTML) Html.fromHtml(d.content(), Html.FROM_HTML_MODE_LEGACY).toString() else d.content().orEmpty()
    }

    /**
     * M4A and Opus take YouTube's stream of that kind. MP3 and FLAC are converted from the best stream there is (the one
     * with the highest bitrate), since that's all the quality they can have.
     */
    private fun pickStream(info: StreamInfo, format: DownloadFormat): AudioStream {
        val usable = info.audioStreams.filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl }
        // Some videos carry dubbed audio tracks too; keep the original.
        val original = usable.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }.ifEmpty { usable }
        val wanted = when (format) {
            DownloadFormat.M4A -> original.filter { it.format == NpFormat.M4A }
            DownloadFormat.OPUS -> original.filter { it.format == NpFormat.WEBMA_OPUS }
            DownloadFormat.MP3, DownloadFormat.FLAC -> original.filter { it.format == NpFormat.M4A || it.format == NpFormat.WEBMA_OPUS }
        }
        return wanted.maxByOrNull { if (it.averageBitrate > 0) it.averageBitrate else it.bitrate }
            ?: throw NoStream(format)
    }

    /** Downloads [url] in 2 MB ranges (YouTube slows down single long requests), reporting the fraction done. */
    private suspend fun fetch(url: String, dest: File, knownLength: Long, progress: (Float) -> Unit) {
        var total = knownLength
        var lastReport = 0f
        RandomAccessFile(dest, "rw").use { file ->
            file.setLength(0)
            var pos = 0L
            var failures = 0
            while (total < 0 || pos < total) {
                currentCoroutineContext().ensureActive()
                val conn = Net.open(url, headers = mapOf("Range" to "bytes=$pos-${pos + CHUNK - 1}"))
                try {
                    val code = conn.responseCode
                    if (code != 200 && code != 206) throw org.schabi.newpipe.extractor.exceptions.HttpResponseException("HTTP error $code")
                    if (code == 200) { file.setLength(0); pos = 0; total = conn.contentLengthLong }
                    conn.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull()?.let { total = it }
                    val buf = ByteArray(64 * 1024)
                    val before = pos
                    conn.inputStream.use { input ->
                        while (true) {
                            // A cancel or pause lands within one read, not at the end of the range: on a slow line a
                            // range takes a minute.
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            file.seek(pos); file.write(buf, 0, n); pos += n
                            if (total > 0) {
                                val p = pos.toFloat() / total
                                if (p - lastReport >= 0.01f) { lastReport = p; progress(p) }
                            }
                        }
                    }
                    failures = 0
                    if (code == 200 || pos == before) break
                } catch (e: IOException) {
                    // Wi-Fi went ("Only on Wi-Fi"): the connection was bound to it, so nothing went over mobile data, and
                    // the song waits for Wi-Fi. Otherwise a short pause (the network may be changing) and another try.
                    when (val next = Retry.next(++failures, allowed())) {
                        Retry.Next.Wait -> throw Paused()
                        Retry.Next.GiveUp -> throw e
                        is Retry.Next.Again -> {
                            kotlinx.coroutines.delay(next.afterMs)
                            if (!allowed()) throw Paused()
                        }
                    }
                } finally {
                    conn.disconnect()
                }
            }
        }
    }

    /** YouTube's streams are DASH pieces (fragmented MP4, WebM); copy the audio into a plain MP4 or Ogg file. */
    private fun remux(src: File, dst: File, format: DownloadFormat) {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(src.path)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: throw IOException("The download has no audio in it")
            ex.selectTrack(track)
            val mux = MediaMuxer(dst.path, if (format == DownloadFormat.M4A) MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4 else MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
            val t = mux.addTrack(ex.getTrackFormat(track))
            mux.start()
            val buf = ByteBuffer.allocate(1 shl 20)
            val bi = MediaCodec.BufferInfo()
            while (true) {
                val size = ex.readSampleData(buf, 0)
                if (size < 0) break
                bi.set(0, size, ex.sampleTime, if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                mux.writeSampleData(t, buf, bi)
                ex.advance()
            }
            mux.stop()
            mux.release()
        } finally {
            ex.release()
        }
    }

    /** Tags, cover and lyrics: jaudiotagger for M4A, MP3 and FLAC; Opus by hand (jaudiotagger can't write Ogg Opus). */
    private fun writeTags(file: File, format: DownloadFormat, tags: Tags, art: Cover.Art?, lyrics: String?) {
        if (format == DownloadFormat.OPUS) {
            val comments = listOf(
                "TITLE" to tags.title, "ARTIST" to tags.artist, "ALBUM" to tags.album.orEmpty(),
                "ALBUMARTIST" to tags.albumArtist, "DATE" to tags.date.orEmpty(),
                "TRACKNUMBER" to (tags.trackNo?.toString() ?: ""), "TRACKTOTAL" to (tags.trackTotal?.toString() ?: ""),
                "LYRICS" to lyrics.orEmpty(),
            )
            val picture = art?.let { OggOpusTags.Picture(it.jpeg, "image/jpeg", it.size, it.size) }
            val tagged = File(file.path + ".tagged")
            try {
                OggOpusTags.write(file, tagged, comments, picture)
                if (!tagged.renameTo(file)) throw IOException("Couldn't finish the Opus file")
            } finally {
                tagged.delete()
            }
            return
        }
        if (format == DownloadFormat.M4A) {
            // What's in this folder is cleared when downloads start, copies that were cut off too ([Downloads.clearPending]).
            M4aTags.write(file, SongCopies(context.packageName, notes = null), ::heard, { android.util.Log.w("BobbeePlus", it) }) { fill(it, tags, art, lyrics) }
        } else {
            val af = AudioFileIO.read(file)
            fill(af.tagOrCreateAndSetDefault, tags, art, lyrics)
            af.commit()
        }
    }

    private fun fill(tag: Tag, tags: Tags, art: Cover.Art?, lyrics: String?) {
        fun set(key: FieldKey, value: String?) { if (!value.isNullOrBlank()) tag.setField(key, value) }
        set(FieldKey.TITLE, tags.title)
        set(FieldKey.ARTIST, tags.artist)
        set(FieldKey.ALBUM, tags.album)
        set(FieldKey.ALBUM_ARTIST, tags.albumArtist)
        set(FieldKey.YEAR, tags.date)
        set(FieldKey.TRACK, tags.trackNo?.toString())
        set(FieldKey.TRACK_TOTAL, tags.trackTotal?.toString())
        set(FieldKey.LYRICS, lyrics)
        if (art != null) {
            if (tag is org.jaudiotagger.tag.flac.FlacTag) {
                // jaudiotagger would measure the picture with javax.imageio, which Android doesn't have; the size is known.
                tag.setField(tag.createArtworkField(art.jpeg, 3, "image/jpeg", "", art.size, art.size, 24, 0))
            } else {
                tag.setField(ArtworkFactory.getNew().apply { binaryData = art.jpeg; mimeType = "image/jpeg"; pictureType = 3 })
            }
        }
    }

    /** [file] as this phone plays it: how long it is, and a fingerprint of all its sound. */
    private fun heard(file: File): String {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(file.path)
            val track = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            ex.selectTrack(track)
            val buf = ByteBuffer.allocate(1 shl 20)
            val sum = MessageDigest.getInstance("SHA-256")
            var pieces = 0
            var last = 0L
            while (true) {
                val size = ex.readSampleData(buf, 0)
                if (size < 0) break
                sum.update(buf.array(), 0, size)
                last = ex.sampleTime
                pieces++
                ex.advance()
            }
            if (pieces == 0) throw IOException("No sound in it")
            return "${ex.getTrackFormat(track).getLong(MediaFormat.KEY_DURATION)} us, $pieces pieces to $last us, ${sum.digest().joinToString("") { "%02x".format(it) }}"
        } finally {
            ex.release()
        }
    }

    private val collection: Uri get() = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    /**
     * Bobbee+'s own files of [videoId] that are still there, newest first. A record is kept only while the file under
     * its id is still the one it names ([Owned]); gone ones and ones whose id now belongs to another file are forgotten.
     */
    private suspend fun mine(videoId: String): List<SavedEntity> = dao.savedOf(videoId).filter { s ->
        val there = Owned.still(s, pathOf(Uri.parse(s.uri)))
        if (!there) dao.forget(s.path)
        there
    }

    /** The names already used in [folder] (in MediaStore, or as files), lower-cased. */
    private fun namesIn(folder: String): Set<String> {
        val out = HashSet<String>()
        runCatching {
            context.contentResolver.query(
                collection, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), "${MediaStore.MediaColumns.RELATIVE_PATH}=?", arrayOf(folder), null,
            )?.use { c -> while (c.moveToNext()) c.getString(0)?.let { out += it.lowercase() } }
        }
        File(android.os.Environment.getExternalStorageDirectory(), folder).list()?.forEach { out += it.lowercase() }
        return out
    }

    /**
     * The file at [path] in MediaStore now, on whichever storage it's on (the phone's own or an SD card), or null when
     * it isn't there.
     */
    @Suppress("DEPRECATION")
    private fun uriOfPath(path: String): Uri? {
        val volumes = runCatching { MediaStore.getExternalVolumeNames(context).toList() }.getOrDefault(emptyList())
        return LibraryCopy.onAnyVolume(volumes) { volume ->
            val audio = MediaStore.Audio.Media.getContentUri(volume)
            runCatching {
                context.contentResolver.query(audio, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DATA}=?", arrayOf(path), null)
                    ?.use { if (it.moveToFirst()) android.content.ContentUris.withAppendedId(audio, it.getLong(0)) else null }
            }.getOrNull()
        }
    }

    @Suppress("DEPRECATION")
    private fun pathOf(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    /**
     * Puts what [input] gives in the library as a file of [videoId] ([format] for the record), under the first of
     * [names] free in [folder]. It goes in as a pending item until it's fully written, so a download that fails or is
     * stopped leaves nothing behind and nothing already there touched. Then, in this order, so the worst a stop can
     * leave is both copies, never neither: the new file is published under the name it was made with and recorded;
     * only then is [replacing] (Bobbee+'s earlier copies, for "Download again") deleted; then the new file takes the
     * freed name, usually the old one's. Once the new file is complete it's finished even if cancelled meanwhile.
     */
    private suspend fun publish(
        input: () -> java.io.InputStream,
        folder: String,
        names: List<String>,
        mime: String,
        format: String,
        videoId: String,
        replacing: List<SavedEntity>,
        done: (Uri, String) -> Unit,
    ) {
        check(Meta.underMusic(folder)) { "Not a folder under Music: $folder" }
        val resolver = context.contentResolver
        /** The first of [names] free in [folder], [mine] counting as free (it's the new file's own). */
        fun free(mine: String? = null): String {
            val taken = namesIn(folder) - mine?.lowercase()
            return names.firstOrNull { it.lowercase() !in taken } ?: names.last()
        }
        val first = free()
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, first)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("Couldn't make the file in $folder")
        try {
            resolver.openOutputStream(uri)!!.use { out -> input().use { it.copyTo(out, 1 shl 16) } }
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        withContext(NonCancellable) {
            val base = android.os.Environment.getExternalStorageDirectory().path + "/"
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            var path = pathOf(uri) ?: (base + folder + first)
            dao.remember(SavedEntity(videoId, format, path, uri.toString(), System.currentTimeMillis()))
            TestStops.at(context, "published")
            val old = replacing.filter { it.uri != uri.toString() }
            if (old.isNotEmpty()) {
                for (copy in old) {
                    // Checked again right before the delete: only the very file the record names goes. A record whose id
                    // now belongs to another file is forgotten, and that file left as it is.
                    if (!Owned.still(copy, pathOf(Uri.parse(copy.uri)))) {
                        dao.forget(copy.path)
                        continue
                    }
                    // Forgotten only once it's gone: a copy that wouldn't delete stays Bobbee+'s, to replace next time.
                    val gone = runCatching { resolver.delete(Uri.parse(copy.uri), null, null) > 0 }.getOrDefault(false) || !File(copy.path).exists()
                    if (gone) dao.forget(copy.path)
                }
                TestStops.at(context, "deleted")
                // A better name freed by the delete (usually the old copy's); the new file keeps its own otherwise.
                val current = path.substringAfterLast('/')
                val name = free(mine = current)
                if (!name.equals(current, ignoreCase = true)) {
                    val renamed = runCatching { resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }, null, null) > 0 }.getOrDefault(false)
                    val now = if (renamed) pathOf(uri) ?: (base + folder + name) else path
                    if (now != path) {
                        dao.forget(path)
                        dao.remember(SavedEntity(videoId, format, now, uri.toString(), System.currentTimeMillis()))
                        path = now
                    }
                }
            }
            done(uri, path)
        }
    }

    companion object {
        private const val CHUNK = 2L * 1024 * 1024

        /** Where a song is put together before it goes into the library. */
        internal fun work(context: Context) = File(context.cacheDir, "downloads")
    }
}

/**
 * Whether a file is still the one Bobbee+ made. downloads.db names each file by its MediaStore id and its path; after
 * a move to a new phone, a restore from backup or a rebuild of the phone's media index, the same id can belong to a
 * different file, maybe one of the user's. So a record counts only while the file under its id is at the record's path
 * (the phone's storage ignores case); otherwise Bobbee+ never deletes, replaces, copies from or skips because of it.
 */
internal object Owned {
    /** [pathNow]: the path MediaStore gives for [s]'s id now, null when there's no such file. */
    fun still(s: SavedEntity, pathNow: String?): Boolean = pathNow != null && pathNow.equals(s.path, ignoreCase = true)
}

/**
 * Where to copy a song already in the library from. The library keeps each file's MediaStore id from its last scan;
 * after MediaStore is rebuilt (and before Bobbee scans again) that id can belong to another file, which would be
 * copied in its place.
 */
internal object LibraryCopy {
    /**
     * [atId] while MediaStore still gives [path] for it ([pathOf]); otherwise the file found again by its path
     * ([byPath]); null when it can't be found, so it isn't counted as a match and the song is downloaded.
     */
    fun <U> address(path: String, atId: U, pathOf: (U) -> String?, byPath: (String) -> U?): U? =
        if (pathOf(atId)?.equals(path, ignoreCase = true) == true) atId else byPath(path)

    /** The first of the storage [volumes] (the phone's own first) where [find] finds the file; the primary one if none are listed. */
    fun <U> onAnyVolume(volumes: Collection<String>, find: (volume: String) -> U?): U? {
        val primary = android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY
        val order = if (volumes.isEmpty()) listOf(primary) else volumes.sortedBy { it != primary }
        return order.firstNotNullOfOrNull(find)
    }
}

/** What a download does after a failed read. */
internal object Retry {
    sealed interface Next {
        /** Downloads mayn't use the network there is now: the song waits (for Wi-Fi). */
        data object Wait : Next
        data class Again(val afterMs: Long) : Next
        data object GiveUp : Next
    }

    /** After the [failures]th failure in a row, with downloads [allowed] on the network there is now or not. */
    fun next(failures: Int, allowed: Boolean): Next = when {
        !allowed -> Next.Wait
        failures > 3 -> Next.GiveUp
        else -> Next.Again(1000L shl (failures - 1).coerceIn(0, 2))
    }
}
