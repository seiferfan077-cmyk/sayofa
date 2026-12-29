package com.sayofa.assistant.dataota

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** قراءة البيان: أي حاجة ناقصة أو مسار برّا النطاق بترجع سبب مكتوب. */
class DataOtaManifestParserTest {

    private val sha = "c".repeat(64)

    private fun json(
        path: String = "models/v1/catalog.json",
        schema: Int = 1,
        bytes: Long = 1200,
    ) = """
        {
          "schema": $schema,
          "packageName": "com.sayofa.assistant",
          "minVersionCode": 200,
          "maxVersionCode": 240,
          "payloadSha256": "$sha",
          "payloadBytes": 1200,
          "issuedAt": "2026-12-20T18:00:00+02:00",
          "note": "كتالوج الموديلات",
          "files": [{"path": "$path", "sha256": "$sha", "bytes": $bytes}]
        }
    """.trimIndent()

    @Test
    fun `a well formed manifest is read`() {
        val outcome = DataOtaManifestParser.parse(json())
        assertTrue(outcome is DataOtaManifestParser.Outcome.Ok)
        val manifest = (outcome as DataOtaManifestParser.Outcome.Ok).manifest
        assertEquals("com.sayofa.assistant", manifest.packageName)
        assertEquals(1, manifest.files.size)
        assertEquals(240L, manifest.maxVersionCode)
    }

    @Test
    fun `an unknown schema is refused`() {
        assertTrue(DataOtaManifestParser.parse(json(schema = 7)) is DataOtaManifestParser.Outcome.Bad)
    }

    @Test
    fun `paths outside the allowed roots are refused`() {
        listOf("../secrets.txt", "/data/data/x", "databases/sayofa.db", "models/../../x", "models/a b.json")
            .forEach { bad ->
                assertTrue(
                    "لازم يترفض: $bad",
                    DataOtaManifestParser.parse(json(path = bad)) is DataOtaManifestParser.Outcome.Bad,
                )
            }
    }

    @Test
    fun `broken json is refused instead of crashing`() {
        assertTrue(DataOtaManifestParser.parse("{not json") is DataOtaManifestParser.Outcome.Bad)
        assertTrue(DataOtaManifestParser.parse("") is DataOtaManifestParser.Outcome.Bad)
    }

    @Test
    fun `a bad file size is refused`() {
        assertTrue(DataOtaManifestParser.parse(json(bytes = 0)) is DataOtaManifestParser.Outcome.Bad)
    }
}
