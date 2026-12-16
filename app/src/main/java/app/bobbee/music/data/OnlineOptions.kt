package app.bobbee.music.data

/**
 * Which audio stream the YouTube page plays: the best there is, a middle one, or the smallest (for mobile data). The
 * streams on offer differ from song to song, so these pick relative to what's there.
 */
enum class OnlineQuality(val label: String) { Best("Best"), Standard("Standard"), DataSaver("Data saver") }
