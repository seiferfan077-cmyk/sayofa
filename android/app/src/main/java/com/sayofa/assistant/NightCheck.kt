package com.sayofa.assistant

/**
 * One honest line about whether a night can run, and if not, why not.
 *
 * The night depends on four things outside its own code: a cloud browser key, an AI key, permission to keep
 * working in the background, and the user having asked for it. When one is missing the queue simply sits there,
 * and "nothing happened last night" is the worst possible way to find out. This turns the state into the one
 * sentence that says what to fix, or nothing at all when everything is in place.
 */
object NightCheck {

    /** The facts the line is built from, so it can be decided and tested without a phone. */
    data class State(
        val hasCloudKey: Boolean,
        val hasPlanner: Boolean,
        val batteryUnrestricted: Boolean,
        val waiting: Int,
        val running: Boolean,
        val armed: Boolean,
        val lastFailure: String = "",
    )

    /** The sentence to show, or null when there is nothing to warn about. */
    fun line(state: State, arabic: Boolean): String? = when {
        !state.hasCloudKey -> if (arabic) {
            "مهام الليل محتاجة مفتاح المتصفح السحابي. من غيره مفيش حاجة تقدر تتصفح والتليفون نايم."
        } else {
            "Night tasks need the cloud browser key. Without it nothing can browse while the phone is asleep."
        }
        !state.hasPlanner -> if (arabic) {
            "مهام الليل محتاجة مفتاح مساعد (Gemini أو DeepSeek أو غيره) عشان تفكر."
        } else {
            "Night tasks need an AI key (Gemini, DeepSeek or another) so they can think."
        }
        state.waiting > 0 && !state.running && state.armed -> if (arabic) {
            "فيه ${state.waiting} مهمة مستنية والليل مش شغال دلوقتي — هيكمّل أول ما التليفون يفضى، أو دوس «ابدأ الليل»."
        } else {
            "${state.waiting} task(s) waiting and the night is not running right now. It picks up when the phone is free, or tap Start tonight."
        }
        state.waiting > 0 && !state.batteryUnrestricted -> if (arabic) {
            "التليفون لسه مسموح له يوقف تطبيقات في الخلفية عشان البطارية، وممكن يقطع الليلة. اسمح لسيوفة يشتغل من غير قيود البطارية."
        } else {
            "The phone may still stop apps in the background to save power, which can cut a night short. Allow Sayofa to run without battery limits."
        }
        state.lastFailure.isNotBlank() && state.waiting == 0 -> if (arabic) {
            "آخر ليلة فيها حاجة وقفت: ${state.lastFailure.take(120)}"
        } else {
            "Something in the last night did not finish: ${state.lastFailure.take(120)}"
        }
        else -> null
    }
}
