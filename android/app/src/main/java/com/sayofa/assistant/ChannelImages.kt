package com.sayofa.assistant

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.sayofa.assistant.dataota.DataOtaApplier
import java.io.File

/**
 * Images the signed data bundle can replace without an APK, such as the send button's icon. A file that is
 * missing, unreadable or absurdly large is ignored and the compiled drawable stays, so a bad bundle can
 * never leave the screen without its button.
 */
object ChannelImages {
    private const val MAX_BYTES = 2 * 1024 * 1024
    private val cache = HashMap<String, Bitmap?>()

    fun clear() = cache.clear()

    /** The send button icon from the bundle, or null to keep the compiled one. */
    fun sendIcon(context: Context): Bitmap? = load(context, "send_icon")

    private fun load(context: Context, name: String): Bitmap? = cache.getOrPut(name) {
        val dir = File(DataOtaApplier.liveDir(context), "assets")
        val file = listOf("$name.webp", "$name.png").map { File(dir, it) }.firstOrNull { it.isFile } ?: return@getOrPut null
        if (file.length() > MAX_BYTES) return@getOrPut null
        runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }
}
