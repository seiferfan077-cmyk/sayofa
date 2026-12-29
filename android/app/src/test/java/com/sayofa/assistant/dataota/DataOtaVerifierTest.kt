package com.sayofa.assistant.dataota

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * قناة تحديث البيانات: كل شرط من الشروط اللي المستخدم طلبها له اختبار، وكل رفض بيقول سببه.
 */
class DataOtaVerifierTest {

    private val sha = "a".repeat(64)

    private fun manifest(
        packageName: String = "com.sayofa.assistant",
        min: Long = 200,
        max: Long = 240,
        bytes: Long = 1000,
        files: List<DataOtaFile> = listOf(DataOtaFile("models/v1/catalog.json", sha, 1000)),
    ) = DataOtaManifest(
        schema = 1,
        packageName = packageName,
        minVersionCode = min,
        maxVersionCode = max,
        payloadSha256 = sha,
        payloadBytes = bytes,
        files = files,
        issuedAt = "2026-12-20T18:00:00+02:00",
        note = "تحديث كتالوج الموديلات",
    )

    private fun rejectKind(decision: DataOtaVerifier.Decision): DataOtaVerifier.Rejection? =
        (decision as? DataOtaVerifier.Decision.Reject)?.kind

    @Test
    fun `a valid signed compatible manifest is accepted`() {
        val decision = DataOtaVerifier.verify(
            manifest = manifest(),
            installedPackageName = "com.sayofa.assistant",
            installedVersionCode = 234,
            signatureValid = true,
            downloadedBytes = 1000,
            actualPayloadSha256 = sha,
        )
        assertTrue(decision is DataOtaVerifier.Decision.Accept)
    }

    @Test
    fun `an unsigned or badly signed manifest is refused first`() {
        val decision = DataOtaVerifier.verify(
            manifest = manifest(),
            installedPackageName = "com.sayofa.assistant",
            installedVersionCode = 234,
            signatureValid = false,
            downloadedBytes = 1000,
            actualPayloadSha256 = sha,
        )
        assertEquals(DataOtaVerifier.Rejection.BAD_SIGNATURE, rejectKind(decision))
    }

    @Test
    fun `a manifest for another package is refused`() {
        val decision = DataOtaVerifier.verify(
            manifest = manifest(packageName = "com.other.app"),
            installedPackageName = "com.sayofa.assistant",
            installedVersionCode = 234,
            signatureValid = true,
            downloadedBytes = 1000,
            actualPayloadSha256 = sha,
        )
        assertEquals(DataOtaVerifier.Rejection.WRONG_PACKAGE, rejectKind(decision))
    }

    @Test
    fun `an incompatible installed version is refused with the reason naming it`() {
        val decision = DataOtaVerifier.verify(
            manifest = manifest(min = 240, max = 250),
            installedPackageName = "com.sayofa.assistant",
            installedVersionCode = 234,
            signatureValid = true,
            downloadedBytes = 1000,
            actualPayloadSha256 = sha,
        )
        assertEquals(DataOtaVerifier.Rejection.INCOMPATIBLE_VERSION, rejectKind(decision))
        assertTrue((decision as DataOtaVerifier.Decision.Reject).reason.contains("234"))
    }

    @Test
    fun `a partial download is never accepted`() {
        val decision = DataOtaVerifier.verify(
            manifest = manifest(),
            installedPackageName = "com.sayofa.assistant",
            installedVersionCode = 234,
            signatureValid = true,
            downloadedBytes = 400,
            actualPayloadSha256 = sha,
        )
        assertEquals(DataOtaVerifier.Rejection.INCOMPLETE_DOWNLOAD, rejectKind(decision))
    }

    @Test
    fun `a hash mismatch is refused and a missing hash is not trusted`() {
        val decision = DataOtaVerifier.verify(
            manifest = manifest(),
            installedPackageName = "com.sayofa.assistant",
            installedVersionCode = 234,
            signatureValid = true,
            downloadedBytes = 1000,
            actualPayloadSha256 = "b".repeat(64),
        )
        assertEquals(DataOtaVerifier.Rejection.HASH_MISMATCH, rejectKind(decision))
        assertEquals(
            DataOtaVerifier.Rejection.HASH_MISMATCH,
            rejectKind(
                DataOtaVerifier.verify(
                    manifest = manifest(),
                    installedPackageName = "com.sayofa.assistant",
                    installedVersionCode = 234,
                    signatureValid = true,
                    downloadedBytes = 1000,
                    actualPayloadSha256 = null,
                ),
            ),
        )
    }

    @Test
    fun `a path outside the allowed roots is refused`() {
        val decision = DataOtaVerifier.verify(
            manifest = manifest(files = listOf(DataOtaFile("databases/sayofa.db", sha, 1000))),
            installedPackageName = "com.sayofa.assistant",
            installedVersionCode = 234,
            signatureValid = true,
            downloadedBytes = 1000,
            actualPayloadSha256 = sha,
        )
        assertEquals(DataOtaVerifier.Rejection.PATH_OUT_OF_SCOPE, rejectKind(decision))
    }
}
