package com.sayofa.assistant

/**
 * What to try after a step failed.
 *
 * A retry that repeats the failed step is not recovery, it is hope. This decides a *different* step from the same
 * page — look for the target further down, type instead of tap, search instead of opening a dead link — and says
 * when to stop and what to tell the user. Pure, so the ladder can be read and tested instead of discovered at
 * runtime.
 */
object Recovery {

    /** One alternative step, with the reason it is worth trying. */
    class Attempt(val note: String, val step: WebStep?)

    /**
     * The next thing to try after [failed] failed, or null when the honest answer is to stop.
     * [attempt] is how many times this same step already failed (1 for the first failure).
     */
    fun next(failed: WebStep, attempt: Int, page: WebPage): Attempt? = when (failed) {
        is WebStep.Tap -> when (attempt) {
            1 -> Attempt("the element was not found: look for it further down the page", WebStep.ScrollBy(600))
            2 -> Attempt("still not there: search the page for the words instead", searchStep(page))
            else -> null
        }
        is WebStep.TypeInto -> when (attempt) {
            1 -> Attempt("the field did not take the text: press enter and read the page again", WebStep.Enter)
            else -> null
        }
        is WebStep.Open -> when (attempt) {
            1 -> Attempt("the address did not open: search for the site name instead", searchStep(page))
            else -> null
        }
        is WebStep.Enter -> when (attempt) {
            1 -> Attempt("enter did nothing: tap the button next to the field", null)
            else -> null
        }
        else -> null
    }

    /** A search for the page's own title is the cheapest second way to reach the same content. */
    private fun searchStep(page: WebPage): WebStep? {
        val query = page.title.ifBlank { page.url.substringAfterLast('/').replace('-', ' ') }.trim()
        if (query.isBlank()) return null
        return WebStep.Open("https://duckduckgo.com/?q=" + java.net.URLEncoder.encode(query, "UTF-8"))
    }

    /** The line the user and the model see when the agent changes its approach. */
    fun note(arabic: Boolean, why: String): String =
        if (arabic) "جرّبت طريقة تانية: $why" else "trying a different way: $why"

    /** The line when there is nothing left worth trying. */
    fun giveUp(arabic: Boolean, step: String): String =
        if (arabic) "وقفت: $step فشلت أكتر من مرة ومفيش طريقة تانية واضحة" else "stopped: $step failed more than once and no clear alternative is left"
}
