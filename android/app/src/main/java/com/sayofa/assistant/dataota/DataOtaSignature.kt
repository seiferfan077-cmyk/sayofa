package com.sayofa.assistant.dataota

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.Signature

/**
 * التحقق من توقيع بيان البيانات بمفتاح سيوفة نفسه.
 *
 * المفتاح اللي بيوقّع الـAPK هو نفسه اللي بيوقّع البيان: بنقرا شهادة التطبيق المتركّب من
 * النظام، وبنستخدم مفتاحها العام. يعني مفيش مفتاح تاني يتضاف للكود، ومفيش طرف خارجي يقدر
 * يدفع تحديث — أي بيان مش موقّع بالمفتاح ده بيترفض قبل أي قراءة.
 */
object DataOtaSignature {

    /** هل التوقيع صالح على المحتوى ده بمفتاح التطبيق المتركّب؟ أي فشل = false. */
    fun verifyWithAppCertificate(context: Context, signedBytes: ByteArray, signatureBytes: ByteArray): Boolean {
        if (signedBytes.isEmpty() || signatureBytes.isEmpty()) return false
        val certificate = appCertificate(context) ?: return false
        return runCatching {
            val verifier = Signature.getInstance("SHA256withRSA")
            verifier.initVerify(certificate.publicKey)
            verifier.update(signedBytes)
            verifier.verify(signatureBytes)
        }.getOrDefault(false)
    }

    /** شهادة التطبيق المتركّب، أو null لو مش قادرين نقراها. */
    fun appCertificate(context: Context): java.security.cert.X509Certificate? = runCatching {
        val info = if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
        }
        val signers = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        } ?: return null
        val first = signers.firstOrNull() ?: return null
        java.security.cert.CertificateFactory.getInstance("X.509")
            .generateCertificate(first.toByteArray().inputStream()) as java.security.cert.X509Certificate
    }.getOrNull()
}
