package com.sayofa.assistant.dataota

import org.json.JSONObject

/**
 * بيان تحديث بيانات (من غير APK): قايمة ملفات ببصماتها، مربوطة بنسخة التطبيق المتركّبة.
 *
 * البيان ده مش موثوق فيه لحد ما يتحقق منه: بيتقرا، بيتحقق، وبعدها بس بيتخزن. أي حاجة مش
 * مطابقة بترجع برفض مكتوب السبب — مفيش قبول صامت.
 */
data class DataOtaManifest(
    val schema: Int,
    val packageName: String,
    val minVersionCode: Long,
    val maxVersionCode: Long,
    val payloadSha256: String,
    val payloadBytes: Long,
    val files: List<DataOtaFile>,
    val issuedAt: String,
    val note: String,
    /** رقم الحزمة التسلسلي. null يعني بيان قديم من غير رقم. */
    val seq: Long? = null,
)

data class DataOtaFile(
    /** مسار نسبي جوه مجلد البيانات المسموح، زي models/v1/catalog.json */
    val path: String,
    val sha256: String,
    val bytes: Long,
)

object DataOtaManifestParser {

    const val SCHEMA = 1

    sealed interface Outcome {
        data class Ok(val manifest: DataOtaManifest) : Outcome
        data class Bad(val reason: String) : Outcome
    }

    /** المجلدات المسموح إن البيانات تتكتب فيها. أي مسار برّاها مرفوض. */
    val allowedRoots = listOf("models/", "identity/", "assets/")

    fun parse(json: String): Outcome {
        val root = runCatching { JSONObject(json) }.getOrNull()
            ?: return Outcome.Bad("البيان مش JSON صالح.")
        val schema = root.optInt("schema", -1)
        if (schema != SCHEMA) return Outcome.Bad("نسخة بيان غير معروفة ($schema).")
        val packageName = root.optString("packageName", "").trim()
        if (packageName.isBlank()) return Outcome.Bad("البيان مش محدّد فيه اسم الحزمة.")
        val minCode = root.optLong("minVersionCode", -1L)
        val maxCode = root.optLong("maxVersionCode", -1L)
        if (minCode <= 0L || maxCode < minCode) return Outcome.Bad("نطاق النسخ في البيان مش صالح.")
        val payloadSha = root.optString("payloadSha256", "").trim().lowercase()
        if (!isSha256(payloadSha)) return Outcome.Bad("بصمة الحمولة مش sha256 صالح.")
        val seq = root.optLong("seq", -1L).takeIf { it >= 0L }
        val payloadBytes = root.optLong("payloadBytes", 0L)
        if (payloadBytes <= 0L) return Outcome.Bad("حجم الحمولة مش معلن.")
        val filesJson = root.optJSONArray("files") ?: return Outcome.Bad("البيان مش فيه قايمة ملفات.")
        val files = mutableListOf<DataOtaFile>()
        for (index in 0 until filesJson.length()) {
            val item = filesJson.optJSONObject(index) ?: return Outcome.Bad("ملف رقم ${index + 1} مش صالح.")
            val path = item.optString("path", "").trim()
            val sha = item.optString("sha256", "").trim().lowercase()
            val bytes = item.optLong("bytes", 0L)
            if (!isAllowedPath(path)) return Outcome.Bad("مسار مرفوض: «$path».")
            if (!isSha256(sha)) return Outcome.Bad("بصمة ملف مش صالحة: «$path».")
            if (bytes <= 0L) return Outcome.Bad("حجم ملف مش معلن: «$path».")
            if (files.any { it.path == path }) return Outcome.Bad("مسار مكرر: «$path».")
            files += DataOtaFile(path = path, sha256 = sha, bytes = bytes)
        }
        if (files.isEmpty()) return Outcome.Bad("البيان مفيهوش أي ملف.")
        return Outcome.Ok(
            DataOtaManifest(
                schema = schema,
                packageName = packageName,
                minVersionCode = minCode,
                maxVersionCode = maxCode,
                payloadSha256 = payloadSha,
                payloadBytes = payloadBytes,
                files = files,
                issuedAt = root.optString("issuedAt", "").trim(),
                note = root.optString("note", "").trim(),
                seq = seq,
            ),
        )
    }

    /** المسار لازم يكون نسبي، جوه مجلد مسموح، ومن غير أي رجوع للخلف. */
    fun isAllowedPath(path: String): Boolean {
        if (path.isBlank() || path.length > 200) return false
        if (path.startsWith("/") || path.startsWith("\\")) return false
        if (path.contains("..") || path.contains("//") || path.contains("\\")) return false
        if (path.any { it.isWhitespace() }) return false
        return allowedRoots.any { path.startsWith(it) }
    }

    fun isSha256(value: String): Boolean =
        value.length == 64 && value.all { it in "0123456789abcdef" }
}
