package com.sayofa.assistant

/**
 * Whether what is on the screen right now is a playing video, so Sayofa can stop listening instead of taking
 * the video's own words as a task.
 *
 * The decision is made from the screen, not from a fixed list of apps: a video surface on screen, a player
 * control, a reels/shorts-style container, or sound coming out of the phone. The package name only raises the
 * score; it is never required, so a new app or a new tab is covered without a code change.
 */
object VideoContext {

    /** What one look at the screen can tell us. All of it comes from the accessibility tree and the audio state. */
    data class Signals(
        val packageName: String = "",
        val hasVideoSurface: Boolean = false,
        val hasPlayerControl: Boolean = false,
        val videoLabels: List<String> = emptyList(),
        val soundPlaying: Boolean = false,
        val videoAreaRatio: Float = 0f,
    )

    /** Words and ids that mark a video surface or a short-video feed, in English and Arabic. */
    private val videoWords = listOf(
        "video", "player", "reels", "reel", "shorts", "short", "story", "stories", "watch", "clip",
        "فيديو", "ريلز", "شورت", "قصة", "ستوري", "مقطع",
    )

    /** Player controls that are only on screen while something is playing or paused mid-way. */
    private val controlWords = listOf(
        "pause", "resume", "seek", "progress", "elapsed", "remaining", "mute", "unmute", "next video",
        "إيقاف مؤقت", "استكمال", "تقديم", "تأخير",
    )

    /**
     * True when the screen is a video the user is watching. A bare video surface with no sound and no controls
     * is not enough on its own: a paused video should not silence Sayofa.
     */
    fun isVideo(signals: Signals): Boolean {
        val text = signals.videoLabels.joinToString(" ").lowercase()
        val videoHint = videoWords.any { it in text }
        val controlHint = controlWords.any { it in text } || signals.hasPlayerControl
        // A video surface with sound, controls, or most of the screen: it is playing.
        if (signals.hasVideoSurface && (signals.soundPlaying || controlHint || signals.videoAreaRatio >= 0.45f)) return true
        // A reels/shorts/story feed: the names say video and something is playing.
        if (videoHint && (signals.soundPlaying || controlHint)) return true
        // A full-screen feed with sound is a video even when the tree names nothing.
        return signals.soundPlaying && signals.videoAreaRatio >= 0.7f
    }

    /** The signals a tree and the phone's audio state give. Pure so the rule can be tested off the phone. */
    fun signalsOf(
        packageName: String,
        classNames: List<String>,
        idsAndLabels: List<String>,
        soundPlaying: Boolean,
        videoAreaRatio: Float,
    ): Signals {
        val lowerClasses = classNames.map { it.lowercase() }
        val surface = lowerClasses.any {
            "surfaceview" in it || "textureview" in it || "videoview" in it || "player" in it
        }
        val text = idsAndLabels.joinToString(" ").lowercase()
        val control = controlWords.any { it in text }
        return Signals(
            packageName = packageName,
            hasVideoSurface = surface,
            hasPlayerControl = control,
            videoLabels = idsAndLabels,
            soundPlaying = soundPlaying,
            videoAreaRatio = videoAreaRatio,
        )
    }
}
