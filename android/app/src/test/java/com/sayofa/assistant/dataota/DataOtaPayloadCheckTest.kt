package com.sayofa.assistant.dataota

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * فحص الحمولة قبل التطبيق: ملف ناقص، ملف زيادة، أو بصمة مختلفة — كلهم يرفضوا بسبابهم.
 */
class DataOtaPayloadCheckTest {

    private val a = "a".repeat(64)
    private val b = "b".repeat(64)

    private fun file(path: String, sha: String, bytes: Long = 100) = DataOtaFile(path, sha, bytes)

    @Test
    fun `matching files pass`() {
        val result = DataOtaPayloadCheck.verify(
            expected = listOf(file("models/v1/catalog.json", a), file("identity/text.json", b)),
            actualSha256 = { path -> if (path == "models/v1/catalog.json") a else b },
            actualPaths = setOf("models/v1/catalog.json", "identity/text.json"),
        )
        assertEquals(DataOtaPayloadCheck.Result.Ok, result)
    }

    @Test
    fun `an extra undeclared file is refused`() {
        val result = DataOtaPayloadCheck.verify(
            expected = listOf(file("models/v1/catalog.json", a)),
            actualSha256 = { a },
            actualPaths = setOf("models/v1/catalog.json", "models/evil.sh"),
        )
        assertTrue(result is DataOtaPayloadCheck.Result.Bad)
        assertTrue((result as DataOtaPayloadCheck.Result.Bad).reason.contains("evil.sh"))
    }

    @Test
    fun `a missing declared file is refused`() {
        val result = DataOtaPayloadCheck.verify(
            expected = listOf(file("models/v1/catalog.json", a)),
            actualSha256 = { null },
            actualPaths = setOf("models/v1/catalog.json"),
        )
        assertTrue(result is DataOtaPayloadCheck.Result.Bad)
    }

    @Test
    fun `a tampered file is refused`() {
        val result = DataOtaPayloadCheck.verify(
            expected = listOf(file("models/v1/catalog.json", a)),
            actualSha256 = { b },
            actualPaths = setOf("models/v1/catalog.json"),
        )
        assertTrue(result is DataOtaPayloadCheck.Result.Bad)
        assertTrue((result as DataOtaPayloadCheck.Result.Bad).reason.contains("بصمة"))
    }

    @Test
    fun `an unsafe path or oversized file is refused`() {
        assertTrue(
            DataOtaPayloadCheck.verify(
                expected = listOf(file("../secret", a)),
                actualSha256 = { a },
                actualPaths = setOf("../secret"),
            ) is DataOtaPayloadCheck.Result.Bad,
        )
        assertTrue(
            DataOtaPayloadCheck.verify(
                expected = listOf(file("models/big.bin", a, bytes = DataOtaPayloadCheck.MAX_FILE_BYTES + 1)),
                actualSha256 = { a },
                actualPaths = setOf("models/big.bin"),
            ) is DataOtaPayloadCheck.Result.Bad,
        )
    }

    @Test
    fun `an empty manifest is refused`() {
        assertTrue(
            DataOtaPayloadCheck.verify(expected = emptyList(), actualSha256 = { null }, actualPaths = emptySet())
                is DataOtaPayloadCheck.Result.Bad,
        )
    }
}
