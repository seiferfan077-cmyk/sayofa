package com.sayofa.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A video talking must not become a task. Each case below is the shape of one real screen: a player with a
 * surface and a pause button, a short-video feed with only names, and a story with a full-screen surface.
 */
class VideoContextTest {

    @Test fun youtubeShortsWhileItPlays() {
        val signals = VideoContext.signalsOf(
            packageName = "com.google.android.youtube",
            classNames = listOf("android.view.SurfaceView", "android.widget.ImageView"),
            idsAndLabels = listOf("reel_watch_fragment_root", "shorts_player", "Pause video"),
            soundPlaying = true,
            videoAreaRatio = 0.82f,
        )
        assertTrue(VideoContext.isVideo(signals))
    }

    @Test fun tiktokFeedWhileItPlays() {
        val signals = VideoContext.signalsOf(
            packageName = "com.zhiliaoapp.musically",
            classNames = listOf("android.view.TextureView"),
            idsAndLabels = listOf("reel_container", "تشغيل", "next video"),
            soundPlaying = true,
            videoAreaRatio = 0.66f,
        )
        assertTrue(VideoContext.isVideo(signals))
    }

    @Test fun snapchatStoryWhileItPlays() {
        val signals = VideoContext.signalsOf(
            packageName = "com.snapchat.android",
            classNames = listOf("android.view.SurfaceView"),
            idsAndLabels = listOf("story_view", "progress", "clip"),
            soundPlaying = true,
            videoAreaRatio = 0.95f,
        )
        assertTrue(VideoContext.isVideo(signals))
    }

    @Test fun aPausedVideoIsNotEnoughToSilenceSayofa() {
        val signals = VideoContext.signalsOf(
            packageName = "com.google.android.youtube",
            classNames = listOf("android.view.SurfaceView"),
            idsAndLabels = listOf("player_view"),
            soundPlaying = false,
            videoAreaRatio = 0.4f,
        )
        assertFalse(VideoContext.isVideo(signals))
    }

    @Test fun musicWithNoVideoSurfaceIsNotAVideo() {
        val signals = VideoContext.signalsOf(
            packageName = "com.spotify.music",
            classNames = listOf("android.widget.FrameLayout"),
            idsAndLabels = listOf("Now playing", "play_pause"),
            soundPlaying = true,
            videoAreaRatio = 0.0f,
        )
        // Sound alone with no video on the screen stays a normal listening state.
        assertFalse(VideoContext.isVideo(signals))
    }

    @Test fun aFullScreenVideoWithNoNamesIsStillAVideo() {
        val signals = VideoContext.signalsOf(
            packageName = "tv.twitch.android.app",
            classNames = listOf("android.view.SurfaceView"),
            idsAndLabels = emptyList(),
            soundPlaying = true,
            videoAreaRatio = 0.88f,
        )
        assertTrue(VideoContext.isVideo(signals))
    }

    @Test fun aChatScreenWithAVideoThumbnailDoesNotSilenceSayofa() {
        val signals = VideoContext.signalsOf(
            packageName = "com.whatsapp",
            classNames = listOf("android.view.TextureView"),
            idsAndLabels = listOf("composer", "send"),
            soundPlaying = false,
            videoAreaRatio = 0.12f,
        )
        assertFalse(VideoContext.isVideo(signals))
    }
}
