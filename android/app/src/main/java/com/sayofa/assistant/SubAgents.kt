package com.sayofa.assistant

/**
 * One page the task actually read, kept so a helper can read it again without the browser.
 * Only what the page said, never what was typed into it.
 */
class SubPage(val url: String, val title: String, val text: String)

/** Work handed to a helper: one lens on the evidence, and the question that lens asks. */
class SubBrief(val id: String, val lens: String, val question: String, val evidence: String)

/**
 * What came back. [covered] is only true when the helper said so: silence is not proof.
 * [answered] is false for a helper that never replied in time, so a timeout is not read as "nothing missing".
 */
class SubReport(
    val id: String,
    val lens: String,
    val findings: List<String>,
    val covered: Boolean,
    val note: String,
    val answered: Boolean = true,
)

/**
 * Helpers that read in parallel.
 *
 * One agent reading a page alone can miss the price that was two lines down, or the fee that was in small print.
 * These helpers never touch the browser: each one is given the pages the task already read and one question, they
 * all answer at the same time, and the parent gets their findings together with what they could not confirm.
 *
 * The rules that make them safe are here, not in the prompt: they are only ever handed text that was read, their
 * answers are parsed into findings with a source, and a helper that says nothing proves nothing.
 */
object SubAgents {

    /** Three readers is enough to catch what one missed; more just costs tokens. */
    const val MAX = 3

    /** Pages handed to the helpers, newest kept. */
    const val PAGES = 4

    /** How much of the pages one helper reads. */
    const val EVIDENCE = 2500

    /** One finding, so a chatty helper cannot fill the parent's next prompt. */
    const val FINDING = 180

    /** The whole merged block. */
    const val MERGED = 900

    /**
     * A second pair of eyes is worth it when the task read more than one page, or when it asks for something
     * countable: a price, a date, a duration. A one-page "open my account" task does not need it.
     */
    fun worthReviewing(goal: String, pages: List<SubPage>): Boolean {
        if (pages.count { it.text.trim().length > 120 } >= 2) return true
        val g = goal.lowercase()
        return NUMERIC_GOAL.any { it in g } && pages.any { it.text.trim().length > 120 }
    }

    /** The lenses, in the session's language, each with the same evidence and a different question. */
    fun briefs(goal: String, pages: List<SubPage>, arabic: Boolean, max: Int = MAX): List<SubBrief> {
        val evidence = evidenceOf(pages, arabic)
        if (evidence.isEmpty()) return emptyList()
        val lenses = if (arabic) ARABIC_LENSES else ENGLISH_LENSES
        return lenses.take(max.coerceIn(1, MAX)).map { (lens, question) ->
            SubBrief(
                id = lens,
                lens = lens,
                question = question + "\n\nGOAL: " + goal.take(200),
                evidence = evidence,
            )
        }
    }

    /** The pages as one block: where each came from, and what it said. Newest pages kept when there are too many. */
    fun evidenceOf(pages: List<SubPage>, arabic: Boolean): String {
        val usable = pages
            .filter { it.text.trim().length > 40 }
            .distinctBy { it.url }
            .takeLast(PAGES)
        if (usable.isEmpty()) return ""
        val head = if (arabic) "الصفحات اللي اتقريت:" else "PAGES READ:"
        return buildString {
            append(head).append('\n')
            for (p in usable) {
                append("URL: ").append(p.url.take(200)).append('\n')
                if (p.title.isNotBlank()) append("TITLE: ").append(p.title.take(120)).append('\n')
                append(p.text.trim().replace('\n', ' ').take(700)).append("\n\n")
            }
        }.take(EVIDENCE)
    }

    /** What a helper is allowed to do: read, and answer in four kinds of line. Nothing else. */
    fun system(arabic: Boolean): String = if (arabic) """
        إنت مساعد قراءة جوه تطبيق سيوفة. مش بتتصفح ومش بتضغط ومش بتفتح حاجة. بتقرا الصفحات اللي اتبعتتلك وترد بالشكل ده بس:
        FIND: جملة واحدة فيها الحاجة اللي لقيتها
        SOURCE: الرابط اللي لقيتها فيه
        VERDICT: covered أو missing
        NOTE: سطر واحد لو فيه تحفظ (اختياري)
        قواعد: مفيش رقم مش مكتوب في النص. لو سؤالك مالوش إجابة في الصفحات، اكتب FIND: none و VERDICT: missing.
        متكتبش كلام تاني غير السطور دي.
    """.trimIndent() else """
        You are a reading helper inside the Sayofa app. You do not browse, tap or open anything. You read the pages
        you were given and answer only in these lines:
        FIND: one sentence with what you found
        SOURCE: the URL it came from
        VERDICT: covered or missing
        NOTE: one line of caution (optional)
        Rules: never a number that is not written in the text. If your question has no answer in the pages, write
        FIND: none and VERDICT: missing. Nothing outside these lines.
    """.trimIndent()

    /**
     * A helper's reply, read strictly: findings carry the source that was in force when they were written, and a
     * reply that never says "covered" counts as not covered.
     */
    fun parse(id: String, lens: String, raw: String): SubReport {
        // A helper writes FIND then SOURCE, so the source belongs to the finding above it, not below.
        val found = ArrayList<String>()
        val sources = ArrayList<Pair<Int, String>>()
        val notes = ArrayList<String>()
        var covered = false
        for (line in raw.lines()) {
            val clean = line.trim().trimStart('-', '*', '•').trim()
            if (clean.isEmpty()) continue
            val lower = clean.lowercase()
            when {
                lower.startsWith("find:") -> {
                    val text = clean.substringAfter(':').trim().take(FINDING)
                    if (text.isNotEmpty() && !text.equals("none", true)) found += text
                }
                lower.startsWith("source:") -> {
                    val url = clean.substringAfter(':').trim().take(200)
                    if (url.isNotEmpty()) sources += found.size - 1 to url
                }
                lower.startsWith("verdict:") -> covered = clean.substringAfter(':').lowercase().contains("covered")
                lower.startsWith("note:") -> clean.substringAfter(':').trim().take(FINDING)
                    .takeIf { it.isNotEmpty() }?.let { notes += it }
            }
        }
        val findings = found.mapIndexed { i, text ->
            val own = sources.firstOrNull { it.first == i }?.second
            val next = sources.firstOrNull { it.first >= i }?.second
            withSource(text, own ?: next.orEmpty())
        }
        return SubReport(id, lens, findings.take(4), covered, notes.joinToString(" ").take(FINDING), answered = true)
    }

    /** Findings first, then the gaps, so the parent reads what it has before what it is missing. */
    fun merge(reports: List<SubReport>, arabic: Boolean): String {
        if (reports.isEmpty()) return ""
        val head = if (arabic) "مراجعة موازية (وكلاء قراءة شافوا الصفحات اللي اتقريت بس):" else
            "PARALLEL REVIEW (reading helpers that saw only the pages read):"
        return buildString {
            append(head).append('\n')
            for (r in reports) {
                append("- ").append(r.lens).append(": ")
                if (!r.answered) {
                    append(if (arabic) "مردش" else "no answer")
                    append('\n')
                    continue
                }
                append(if (r.covered) (if (arabic) "غطّى" else "covered") else (if (arabic) "ناقص" else "missing"))
                if (r.findings.isNotEmpty()) append(" — ").append(r.findings.joinToString(" ؛ "))
                if (r.note.isNotEmpty()) append(" (").append(r.note).append(')')
                append('\n')
            }
        }.take(MERGED)
    }

    /**
     * True when a helper that did answer said it could not confirm something: the parent gets one more look, not a
     * false finish. A helper that never answered changes nothing, because a timeout is not a finding.
     */
    fun needsAnotherLook(reports: List<SubReport>): Boolean =
        reports.any { it.answered && !it.covered && (it.findings.isNotEmpty() || it.note.isNotEmpty()) }

    /** The line the user sees when the helpers came back, so a second look is visible instead of silent. */
    fun line(reports: List<SubReport>, arabic: Boolean): String {
        val count = reports.count { it.answered && it.findings.isNotEmpty() }
        val asked = reports.count { it.answered }
        return if (arabic) "مراجعة: $count من $asked لقوا حاجة في الصفحات."
        else "Review: $count of $asked found something in the pages."
    }

    private fun withSource(text: String, source: String): String =
        if (source.isEmpty()) text else "$text [$source]"

    private val ARABIC_LENSES = listOf(
        "الأرقام" to "استخرج كل رقم يهم الهدف: سعر، مدة، تاريخ، كمية، نسبة. سطر FIND لكل رقم مع SOURCE.",
        "الشروط" to "استخرج الشروط والقيود: رسوم، شحن، إرجاع، مواعيد، شروط استخدام. سطر FIND لكل شرط.",
        "الناقص" to "قول إيه اللي الهدف محتاجه ومش موجود في الصفحات. VERDICT: missing لو فيه حاجة ناقصة.",
    )

    private val ENGLISH_LENSES = listOf(
        "numbers" to "Extract every number the goal needs: price, duration, date, quantity, percentage. One FIND each.",
        "conditions" to "Extract the conditions and limits: fees, shipping, returns, hours, terms. One FIND each.",
        "gaps" to "Say what the goal needs that these pages do not show. VERDICT: missing when something is missing.",
    )

    private val NUMERIC_GOAL = listOf(
        "سعر", "بكام", "كام", "أرخص", "ارخص", "أفضل", "افضل", "قارن", "مقارنة", "مدة", "ميعاد",
        "price", "cost", "cheap", "best", "compare", "how much", "when", "how long",
    )
}
