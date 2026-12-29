package com.sayofa.assistant.dataota

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** مسارات الحزمة: ملفات في الجذر مرفوضة، واللي جوه مجلد مسموح بيعدي. */
class DataOtaPathScopeTest {

    @Test
    fun `a file at the package root is out of scope`() {
        assertFalse(DataOtaManifestParser.isAllowedPath("reactions.json"))
    }

    @Test
    fun `the same file under assets is allowed`() {
        assertTrue(DataOtaManifestParser.isAllowedPath("assets/reactions.json"))
        assertTrue(DataOtaManifestParser.isAllowedPath("models/catalog.json"))
    }

    @Test
    fun `climbing out of the folder is refused`() {
        assertFalse(DataOtaManifestParser.isAllowedPath("assets/../secrets.txt"))
        assertFalse(DataOtaManifestParser.isAllowedPath("/data/data/x"))
    }
}
