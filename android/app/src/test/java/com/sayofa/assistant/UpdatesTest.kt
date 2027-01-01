package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    @Test fun readsTheVersionFromTheRedirect() {
        assertEquals("1.4.0", Updates.versionIn("https://github.com/seiferfan077-cmyk/sayofa-assistant-updates/releases/tag/v1.4.0"))
        assertNull(Updates.versionIn("https://github.com/login"))
        assertNull(Updates.versionIn(null))
    }

    @Test fun onlyAHigherVersionIsAnUpdate() {
        assertTrue(Updates.isNewer("1.0.10", "1.0.9"))
        assertTrue(Updates.isNewer("1.1", "1.0.9"))
        assertFalse(Updates.isNewer("1.0.5", "1.0.5"))
        assertFalse(Updates.isNewer("1.0.4", "1.0.5"))
        assertFalse(Updates.isNewer(null, "1.0.5"))
    }

    @Test fun readsTheChecksumFile() {
        val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertEquals(hash, Updates.shaIn("$hash  Sayofa.apk\n"))
        assertEquals(hash, Updates.shaIn(hash.uppercase()))
        assertNull(Updates.shaIn(""))
        assertNull(Updates.shaIn(null))
        assertNull(Updates.shaIn("not-a-checksum  Sayofa.apk"))
        assertNull(Updates.shaIn("ba7816bf"))
    }

    @Test fun hashesTheBytes() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Updates.sha256("abc".toByteArray()))
    }

    @Test fun onlyAMatchingChecksumPasses() {
        val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertTrue(Updates.matches(hash, hash))
        assertTrue(Updates.matches(hash.uppercase(), hash))
        assertFalse(Updates.matches(hash, hash.dropLast(1) + "e"))
        assertFalse(Updates.matches(null, hash))
        assertFalse(Updates.matches("", ""))
    }

    @Test fun theChannelIsTheAppsOwnRepository() {
        assertTrue(Updates.APK_URL.startsWith("https://github.com/${Updates.REPO}/releases/latest/download/"))
        assertEquals(Updates.APK_URL + ".sha256", Updates.SHA_URL)
    }

    @Test fun anUpdateIsAddressedByItsOwnTag() {
        assertEquals(
            "https://github.com/seiferfan077-cmyk/sayofa-assistant-updates/releases/download/v1.5.58/Sayofa.apk",
            Updates.apkUrl("1.5.58"),
        )
    }
}
