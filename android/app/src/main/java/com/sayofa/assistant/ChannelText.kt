package com.sayofa.assistant

import android.content.Context

/**
 * The texts a signed data bundle can change without an APK. Android's `Context.getString` is final, so a
 * text is looked up here at the places that draw it: the channel value wins when the bundle has one for
 * that resource name, and the compiled string is used otherwise.
 */
object ChannelText {
    fun get(context: Context, id: Int): String {
        val name = runCatching { context.resources.getResourceEntryName(id) }.getOrNull()
        val lang = when {
            context.resources.configuration.locales[0].language == "ar" -> "ar"
            else -> "en"
        }
        val override = name?.let { ChannelData.text(lang, it) }
        return override ?: context.getString(id)
    }

    fun get(context: Context, id: Int, vararg args: Any): String {
        val name = runCatching { context.resources.getResourceEntryName(id) }.getOrNull()
        val lang = if (context.resources.configuration.locales[0].language == "ar") "ar" else "en"
        val override = name?.let { ChannelData.text(lang, it) }
        return if (override != null) String.format(override, *args) else context.getString(id, *args)
    }
}
