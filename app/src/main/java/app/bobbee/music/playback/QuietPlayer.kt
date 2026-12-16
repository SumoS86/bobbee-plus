@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package app.bobbee.music.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player

/**
 * The media session's player for a queue with YouTube songs (Bobbee+ only; Bobbee's session player is a plain
 * [WindowedPlayer]). A paused YouTube song that loses its network stops trying, which the player counts as an error (and
 * it stops, idle). The session would show that as a failed song, or drop the controls for an idle player, though all the
 * listener did was pause. So such an error ([isQuiet], see PlayerHub.isQuietError) is kept from the session, and the
 * song shows paused.
 *
 * It sits on [WindowedPlayer], so the session also sees only part of a long queue. Each listener comes to it wrapped
 * anew ([Quiet]); WindowedPlayer finds the one it was added with by equality, so taking a listener off takes it off the
 * player underneath (whose ForwardingPlayer only knows the very object it was given).
 */
internal open class QuietPlayer(player: Player, private val isQuiet: (PlaybackException) -> Boolean) : WindowedPlayer(player) {
    // Judged once, when it first comes: an error that comes while playing stays an error after the pause that follows.
    private var judged: PlaybackException? = null
    private var judgedQuiet = false

    private fun quiet(error: PlaybackException?): Boolean {
        if (error == null) return false
        if (error !== judged) {
            judged = error
            judgedQuiet = isQuiet(error)
        }
        return judgedQuiet
    }

    // Idle but paused and waiting, as far as the session is concerned: buffering, which it shows paused.
    private fun shownState(state: Int) = if (state == Player.STATE_IDLE && quiet(super.getPlayerError())) Player.STATE_BUFFERING else state

    override fun getPlayerError(): PlaybackException? = super.getPlayerError()?.takeUnless(::quiet)
    override fun getPlaybackState(): Int = shownState(super.getPlaybackState())
    override fun addListener(listener: Player.Listener) = super.addListener(Quiet(listener))
    override fun removeListener(listener: Player.Listener) = super.removeListener(Quiet(listener))

    /**
     * Passes everything on, except a quiet error (see [quiet]). Every callback is written out: Kotlin's `by` doesn't
     * pass on the interface's default methods, so they'd be lost. Equal for one listener, so a new one finds the one
     * added (see the class's note).
     */
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    private inner class Quiet(private val listener: Player.Listener) : Player.Listener {
        override fun onPlayerErrorChanged(error: PlaybackException?) = listener.onPlayerErrorChanged(error?.takeUnless(::quiet))
        override fun onPlayerError(error: PlaybackException) { if (!quiet(error)) listener.onPlayerError(error) }
        override fun onPlaybackStateChanged(playbackState: Int) = listener.onPlaybackStateChanged(shownState(playbackState))
        override fun onPlayerStateChanged(playWhenReady: Boolean, playbackState: Int) = listener.onPlayerStateChanged(playWhenReady, shownState(playbackState))

        override fun onEvents(player: Player, events: Player.Events) = listener.onEvents(player, events)
        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = listener.onTimelineChanged(timeline, reason)
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = listener.onMediaItemTransition(mediaItem, reason)
        override fun onTracksChanged(tracks: androidx.media3.common.Tracks) = listener.onTracksChanged(tracks)
        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) = listener.onMediaMetadataChanged(mediaMetadata)
        override fun onPlaylistMetadataChanged(mediaMetadata: MediaMetadata) = listener.onPlaylistMetadataChanged(mediaMetadata)
        override fun onIsLoadingChanged(isLoading: Boolean) = listener.onIsLoadingChanged(isLoading)
        override fun onLoadingChanged(isLoading: Boolean) = listener.onLoadingChanged(isLoading)
        override fun onAvailableCommandsChanged(availableCommands: Player.Commands) = listener.onAvailableCommandsChanged(availableCommands)
        override fun onTrackSelectionParametersChanged(parameters: androidx.media3.common.TrackSelectionParameters) =
            listener.onTrackSelectionParametersChanged(parameters)
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = listener.onPlayWhenReadyChanged(playWhenReady, reason)
        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) =
            listener.onPlaybackSuppressionReasonChanged(playbackSuppressionReason)
        override fun onIsPlayingChanged(isPlaying: Boolean) = listener.onIsPlayingChanged(isPlaying)
        override fun onRepeatModeChanged(repeatMode: Int) = listener.onRepeatModeChanged(repeatMode)
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = listener.onShuffleModeEnabledChanged(shuffleModeEnabled)
        override fun onPositionDiscontinuity(reason: Int) = listener.onPositionDiscontinuity(reason)
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) =
            listener.onPositionDiscontinuity(oldPosition, newPosition, reason)
        override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) =
            listener.onPlaybackParametersChanged(playbackParameters)
        override fun onSeekBackIncrementChanged(seekBackIncrementMs: Long) = listener.onSeekBackIncrementChanged(seekBackIncrementMs)
        override fun onSeekForwardIncrementChanged(seekForwardIncrementMs: Long) = listener.onSeekForwardIncrementChanged(seekForwardIncrementMs)
        override fun onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs: Long) =
            listener.onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs)
        override fun onAudioSessionIdChanged(audioSessionId: Int) = listener.onAudioSessionIdChanged(audioSessionId)
        override fun onAudioAttributesChanged(audioAttributes: androidx.media3.common.AudioAttributes) = listener.onAudioAttributesChanged(audioAttributes)
        override fun onVolumeChanged(volume: Float) = listener.onVolumeChanged(volume)
        override fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) = listener.onSkipSilenceEnabledChanged(skipSilenceEnabled)
        override fun onDeviceInfoChanged(deviceInfo: androidx.media3.common.DeviceInfo) = listener.onDeviceInfoChanged(deviceInfo)
        override fun onDeviceVolumeChanged(volume: Int, muted: Boolean) = listener.onDeviceVolumeChanged(volume, muted)
        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) = listener.onVideoSizeChanged(videoSize)
        override fun onSurfaceSizeChanged(width: Int, height: Int) = listener.onSurfaceSizeChanged(width, height)
        override fun onRenderedFirstFrame() = listener.onRenderedFirstFrame()
        override fun onCues(cues: MutableList<androidx.media3.common.text.Cue>) = listener.onCues(cues)
        override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) = listener.onCues(cueGroup)
        override fun onMetadata(metadata: androidx.media3.common.Metadata) = listener.onMetadata(metadata)

        override fun equals(other: Any?) = other is Quiet && other.listener == listener
        override fun hashCode() = listener.hashCode()
    }
}
