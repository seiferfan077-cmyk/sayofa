package com.sayofa.assistant

/**
 * Simplified markdown parser for assistant replies. It is built to survive streaming: an opened
 * marker stays plain text and an unclosed fence runs to the end instead of eating the text.
 * Ported from the old Sayofa chat so the replies look the same.
 */
sealed interface RichBlock {
    data class Paragraph(val spans: List<RichSpan>) : RichBlock
    data class Heading(val text: String) : RichBlock
    /** The one bigger line: bigger type only, same color as the text, not a heading. */
    data class Lead(val text: String) : RichBlock
    /** A plain fence (``` with no language) is drawn as a ready-to-copy message card. */
    data class FencedBlock(val text: String) : RichBlock
    /** A fence with a language is drawn as a code card. */
    data class CodeBlock(val language: String?, val code: String) : RichBlock
    /** Consecutive items are drawn as cards. */
    data class ItemCards(val items: List<String>) : RichBlock
}

sealed interface RichSpan {
    data class Plain(val text: String) : RichSpan
    /** **bold** in the reply: the red run. */
    data class Emphasis(val text: String) : RichSpan
    /** ==text== in the reply: the green marker behind the point. */
    data class Highlight(val text: String) : RichSpan
}

object SayofaRichText {

    private const val FENCE = "```"

    fun parse(markdown: String, streaming: Boolean = false): List<RichBlock> {
        if (markdown.isBlank()) return emptyList()
        val blocks = mutableListOf<RichBlock>()
        val paragraph = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraph.isEmpty()) return
            val text = paragraph.joinToString("\n").trim()
            paragraph.clear()
            if (text.isNotEmpty()) blocks += RichBlock.Paragraph(parseSpans(text))
        }

        val lines = markdown.replace("\r\n", "\n").split('\n')
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            val trimmed = line.trim()

            if (trimmed.startsWith(FENCE)) {
                flushParagraph()
                val language = trimmed.removePrefix(FENCE).trim().ifBlank { null }
                val body = mutableListOf<String>()
                index += 1
                var closed = false
                while (index < lines.size) {
                    val inner = lines[index]
                    if (inner.trim().startsWith(FENCE)) {
                        closed = true
                        index += 1
                        break
                    }
                    body += inner
                    index += 1
                }
                val text = body.joinToString("\n").trimEnd('\n')
                blocks += if (!closed && !streaming && text.isEmpty()) {
                    // An empty fence that is not closed and not being written: no empty block.
                    RichBlock.Paragraph(listOf(RichSpan.Plain(FENCE)))
                } else if (language == null) {
                    RichBlock.FencedBlock(text)
                } else {
                    RichBlock.CodeBlock(language, text)
                }
                continue
            }

            if (trimmed.startsWith(">>")) {
                flushParagraph()
                blocks += RichBlock.Lead(trimmed.removePrefix(">>").trim())
                index += 1
                continue
            }
            if (trimmed.startsWith("#")) {
                flushParagraph()
                blocks += RichBlock.Heading(trimmed.trimStart('#').trim())
                index += 1
                continue
            }

            if (isItem(trimmed)) {
                flushParagraph()
                val items = mutableListOf<String>()
                while (index < lines.size && isItem(lines[index].trim())) {
                    items += itemText(lines[index].trim())
                    index += 1
                }
                blocks += RichBlock.ItemCards(items)
                continue
            }

            if (trimmed.isEmpty()) {
                flushParagraph()
                index += 1
                continue
            }

            paragraph += line
            index += 1
        }
        flushParagraph()
        return blocks
    }

    private fun isItem(line: String): Boolean =
        line.startsWith("- ") || line.startsWith("* ") ||
            Regex("^\\d+[.)]\\s+").containsMatchIn(line)

    private fun itemText(line: String): String = when {
        line.startsWith("- ") || line.startsWith("* ") -> line.drop(2).trim()
        else -> line.replaceFirst(Regex("^\\d+[.)]\\s+"), "").trim()
    }

    /** Splits text into plain runs, red emphasis and green marker. An open marker stays plain. */
    fun parseSpans(text: String): List<RichSpan> {
        val spans = mutableListOf<RichSpan>()
        val plain = StringBuilder()
        var index = 0

        fun flushPlain() {
            if (plain.isNotEmpty()) {
                spans += RichSpan.Plain(plain.toString())
                plain.clear()
            }
        }

        while (index < text.length) {
            if (text.startsWith("**", index)) {
                val end = text.indexOf("**", index + 2)
                if (end > index + 2) {
                    flushPlain()
                    spans += RichSpan.Emphasis(text.substring(index + 2, end))
                    index = end + 2
                    continue
                }
            }
            if (text.startsWith("==", index)) {
                val end = text.indexOf("==", index + 2)
                if (end > index + 2) {
                    flushPlain()
                    spans += RichSpan.Highlight(text.substring(index + 2, end))
                    index = end + 2
                    continue
                }
            }
            plain.append(text[index])
            index += 1
        }
        flushPlain()
        return spans
    }
}

/**
 * Design limits from the reference image: more than one red run in a paragraph is fine and the green
 * marker can repeat, but one bigger line and one heading per reply. Anything over becomes plain text
 * instead of disappearing, so no words are lost.
 */
fun SayofaRichText.enforceLimits(blocks: List<RichBlock>): List<RichBlock> {
    var headingSeen = false
    var leadSeen = false
    return blocks.map { block ->
        when (block) {
            is RichBlock.Lead -> if (leadSeen) {
                RichBlock.Paragraph(listOf(RichSpan.Plain(block.text)))
            } else {
                leadSeen = true
                block
            }
            is RichBlock.Heading -> if (headingSeen) {
                RichBlock.Paragraph(listOf(RichSpan.Plain(block.text)))
            } else {
                headingSeen = true
                block
            }
            else -> block
        }
    }
}
