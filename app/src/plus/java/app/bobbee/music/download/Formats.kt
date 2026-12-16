package app.bobbee.music.download

/**
 * The formats Bobbee+ saves in. M4A and Opus are YouTube's own streams put in a normal file, as YouTube sends them;
 * MP3 and FLAC are converted from the best stream, so they're no better than it.
 */
enum class DownloadFormat(val ext: String, val mime: String, val label: String, val note: String, val converted: Boolean) {
    M4A("m4a", "audio/mp4", "M4A", "As YouTube sends it (AAC). Plays everywhere", converted = false),
    OPUS("opus", "audio/ogg", "Opus", "As YouTube sends it. The best sound for the size", converted = false),
    MP3("mp3", "audio/mpeg", "MP3", "Converted. For players that only take MP3", converted = true),
    FLAC("flac", "audio/flac", "FLAC", "Converted. Bigger files, no better sound than the source", converted = true),
    ;

    companion object {
        val mp3Rates = listOf(320, 256, 192, 128)
    }
}

/** What a download is saved as: a format, and for MP3 its bitrate. */
data class DownloadAs(val format: DownloadFormat, val mp3Kbps: Int = 320) {
    val label: String get() = if (format == DownloadFormat.MP3) "MP3 $mp3Kbps kbps" else format.label
}
