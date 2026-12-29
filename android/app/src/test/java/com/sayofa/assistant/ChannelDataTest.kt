package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ChannelDataTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun bundle(strings: String? = null, theme: String? = null, flags: String? = null, providers: String? = null) {
        val assets = File(tmp.root, "assets").apply { mkdirs() }
        strings?.let { File(assets, "strings.json").writeText(it) }
        theme?.let { File(assets, "theme.json").writeText(it) }
        flags?.let { File(assets, "flags.json").writeText(it) }
        providers?.let { File(assets, "providers.json").writeText(it) }
        ChannelData.initFrom(tmp.root)
    }

    @Test fun aTextFromTheBundleWinsAndAMissingKeyFallsBack() {
        bundle(strings = """{"ar":{"app_name":"سيوفة"},"en":{"app_name":"Sayofa"}}""")
        assertEquals("Sayofa", ChannelData.text("en", "app_name"))
        assertEquals("سيوفة", ChannelData.text("ar", "app_name"))
        assertNull(ChannelData.text("en", "no_such_key"))
        assertNull(ChannelData.text("fr", "app_name"))
    }

    @Test fun anEmptyValueIsNotAnOverride() {
        bundle(strings = """{"en":{"update_button":""}}""")
        assertNull(ChannelData.text("en", "update_button"))
    }

    @Test fun aBrokenFileLeavesEveryGetterOnItsDefault() {
        bundle(strings = "{not json", theme = "[[[", flags = "nope", providers = "nope")
        assertNull(ChannelData.text("en", "app_name"))
        assertNull(ChannelData.number("pointerRadiusDp"))
        assertNull(ChannelData.color("pointerColor"))
        assertNull(ChannelData.flag("pulseEnabled"))
        assertNull(ChannelData.providerTitle("gemini_live"))
    }

    @Test fun numbersAndColoursComeThroughAndBadValuesAreIgnored() {
        bundle(theme = """{"pointerRadiusDp":25,"pointerPressScale":1.28,"glowStrength":0.45,"pointerColor":"#715E52","badColor":"715E52","badNumber":"wide"}""")
        assertEquals(25f, ChannelData.number("pointerRadiusDp")!!, 0.001f)
        assertEquals(1.28f, ChannelData.number("pointerPressScale")!!, 0.001f)
        assertEquals(0xFF715E52.toInt(), ChannelData.color("pointerColor"))
        assertNull(ChannelData.color("badColor"))
        assertNull(ChannelData.number("badNumber"))
    }

    @Test fun aFlagIsOnlyAnOverrideWhenTheBundleSaysIt() {
        bundle(flags = """{"pulseEnabled":false}""")
        assertEquals(false, ChannelData.flag("pulseEnabled"))
        assertNull(ChannelData.flag("somethingElse"))
    }

    @Test fun providerTitlesCanBeCorrectedButIdsCannot() {
        bundle(providers = """{"titles":{"gemini_live":"Gemini Live","":""}}""")
        assertEquals("Gemini Live", ChannelData.providerTitle("gemini_live"))
        assertNull(ChannelData.providerTitle(""))
        assertNull(ChannelData.providerTitle("claude"))
    }

    @Test fun noBundleMeansNoOverrides() {
        ChannelData.initFrom(File(tmp.root, "missing"))
        assertNull(ChannelData.text("en", "app_name"))
        assertNull(ChannelData.flag("pulseEnabled"))
        assertTrue(ChannelData.providerTitle("sayofa") == null)
    }
}

/** The kill switch: one signed file turns every channel value off without an APK. */
class ChannelDataKillSwitchTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun bundleWith(enabled: Boolean) {
        val assets = File(tmp.root, "assets").apply { mkdirs() }
        File(assets, "flags.json").writeText("""{"enabled":$enabled,"pulseEnabled":false}""")
        File(assets, "strings.json").writeText("""{"en":{"app_name":"Sayofa"}}""")
        File(assets, "theme.json").writeText("""{"pointerRadiusDp":30}""")
        File(assets, "providers.json").writeText("""{"titles":{"claude":"Claude"}}""")
        ChannelData.initFrom(tmp.root)
    }

    @Test fun enabledFalseTurnsEverythingOff() {
        bundleWith(false)
        assertNull(ChannelData.text("en", "app_name"))
        assertNull(ChannelData.number("pointerRadiusDp"))
        assertNull(ChannelData.flag("pulseEnabled"))
        assertNull(ChannelData.providerTitle("claude"))
    }

    @Test fun aMissingFlagMeansOn() {
        bundleWith(true)
        assertEquals(30f, ChannelData.number("pointerRadiusDp")!!, 0.001f)
        assertEquals(false, ChannelData.flag("pulseEnabled"))
    }
}
