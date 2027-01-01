package com.sayofa.assistant

import org.json.JSONArray
import org.json.JSONObject

/** One thing on the page the agent can point at. [id] is the number it sees and says back. */
class WebElement(val ref: String, val role: String, val label: String, val value: String) {
    /** The number the model writes after #, which is the reference itself ("7" or "f2-7"). */
    val id: String get() = ref
}

/** What the page looks like right now: where we are, what it says, and what can be touched. */
class WebPage(
    val url: String,
    val title: String,
    val text: String,
    val elements: List<WebElement>,
    /** Frames from another site: the page can be read, those parts cannot. */
    val unreadableFrames: Int = 0,
) {
    /** The table the model reads. Same shape as the phone's own screen table, so one prompt style covers both. */
    fun describe(limit: Int = 90): String = buildString {
        append("URL: ").append(url.ifEmpty { "-" }).append('\n')
        append("TITLE: ").append(title.ifEmpty { "-" }).append('\n')
        if (text.isNotBlank()) append("TEXT: ").append(text.take(900).replace('\n', ' ')).append('\n')
        val numbers = PageDigest.numbers(text)
        if (numbers.isNotEmpty()) {
            append("NUMBERS: ")
            append(numbers.joinToString(" | ") { Observation.quote(it) })
            append('\n')
        }
        val terms = PageDigest.terms(text)
        if (terms.isNotEmpty()) {
            append("TERMS: ")
            append(terms.joinToString(" | ") { Observation.quote(it) })
            append('\n')
        }
        PageDigest.hurdle(text, elements)?.let { append("HURDLE: ").append(it).append('\n') }
        append("ELEMENTS:\n")
        elements.take(limit).forEach { e ->
            append('#').append(e.id).append(' ').append(e.role)
            if (e.label.isNotEmpty()) append(' ').append(Observation.quote(e.label))
            if (e.value.isNotEmpty()) append(" = ").append(Observation.quote(e.value))
            append('\n')
        }
        if (unreadableFrames > 0) {
            append("NOTE: ").append(unreadableFrames)
                .append(" frame(s) from another site cannot be read. If the thing you need is inside one, say so with stop.\n")
        }
        if (elements.isEmpty()) append("(no elements: the page may still be loading)\n")
    }

    companion object {
        /** Reads the JSON the page script returns. A page that sends nothing readable is an empty page, not a crash. */
        fun fromJson(raw: String?): WebPage {
            val text = raw?.trim().orEmpty()
            // evaluateJavascript hands back the script's string as a JSON string literal: unwrap it properly.
            val unwrapped = if (text.startsWith("\"")) {
                runCatching { JSONObject("{\"v\":$text}").optString("v") }.getOrDefault(text)
            } else text
            val obj = runCatching { JSONObject(unwrapped) }.getOrNull() ?: return WebPage("", "", "", emptyList())
            val items = obj.optJSONArray("elements") ?: JSONArray()
            val elements = ArrayList<WebElement>(items.length())
            for (i in 0 until items.length()) {
                val o = items.optJSONObject(i) ?: continue
                elements += WebElement(
                    ref = o.optString("id", (i + 1).toString()),
                    role = o.optString("role").take(24),
                    label = o.optString("label").take(80),
                    value = o.optString("value").take(60),
                )
            }
            return WebPage(
                url = obj.optString("url").take(300),
                title = obj.optString("title").take(160),
                text = obj.optString("text").take(3000),
                elements = elements,
                unreadableFrames = obj.optInt("frames", 0),
            )
        }
    }
}

/** The JavaScript the page runs. Written once, kept small, and never trusts the page. */
object WebScripts {
    /** Numbers every visible control so the model can say "tap #7" instead of guessing coordinates. */
    val SNAPSHOT = """
        (function(){
          try {
            var out=[]; var n=0; var hiddenFrames=0;
            function collect(doc, prefix){
              var all=doc.querySelectorAll('a,button,input,textarea,select,[role=button],[role=link],[role=tab],[onclick]');
              for (var i=0;i<all.length && out.length<120;i++){
                var e=all[i]; var r=e.getBoundingClientRect();
                if(!r || r.width<4 || r.height<4) continue;
                if(r.bottom<-40 || r.top>window.innerHeight*4) continue;
                if(e.type==='hidden') continue;
                n++;
                var ref=prefix+n;
                try { e.setAttribute('data-sayofa-id', String(ref)); } catch(x) { continue; }
                var label=(e.innerText||e.value||e.getAttribute('aria-label')||e.getAttribute('placeholder')||e.getAttribute('title')||e.getAttribute('name')||'').replace(/\s+/g,' ').trim().slice(0,80);
                var role=e.tagName.toLowerCase(); if(e.type) role+=':'+e.type;
                if(e.disabled) role+=' (disabled)';
                if(e.checked) role+=' (checked)';
                var val=(e.value||'').replace(/\s+/g,' ').trim().slice(0,60);
                out.push({id:ref,role:role,label:label,value:val});
              }
            }
            collect(document, '');
            // Same-origin frames are part of the page; a frame from another site cannot be read, and saying so is
            // better than a page that silently looks empty.
            var frames=document.querySelectorAll('iframe');
            for (var f=0; f<frames.length && out.length<120; f++){
              try {
                var d=frames[f].contentDocument;
                if(d && d.body) collect(d, 'f' + (f+1) + '-');
                else hiddenFrames++;
              } catch(x) { hiddenFrames++; }
            }
            var body=document.body?document.body.innerText:'';
            return JSON.stringify({url:location.href,title:document.title,text:(body||'').slice(0,3000),frames:hiddenFrames,elements:out});
          } catch(err) { return JSON.stringify({url:location.href,title:document.title,text:'',elements:[]}); }
        })()
    """.trimIndent()

    private fun find(ref: String) = "document.querySelector('[data-sayofa-id=\"$ref\"]')"

    fun click(ref: String) = """
        (function(){var e=${find(ref)}; if(!e) return 'missing'; try{e.scrollIntoView({block:'center'});}catch(x){} e.click(); return 'ok';})()
    """.trimIndent()

    /** Fills a field the way a person does: the value, then the events the page listens for. */
    fun type(ref: String, text: String) = """
        (function(){var e=${find(ref)}; if(!e) return 'missing'; e.focus();
          var v=${JSONObject.quote(text)};
          if('value' in e){e.value=v;} else {e.textContent=v;}
          e.dispatchEvent(new Event('input',{bubbles:true}));
          e.dispatchEvent(new Event('change',{bubbles:true}));
          return 'ok';})()
    """.trimIndent()

    fun scroll(dy: Int) = "window.scrollBy(0, $dy); 'ok'"

    /** Presses Enter in the focused field: the way a search box submits without hunting for a button. */
    val ENTER = """
        (function(){var e=document.activeElement||document.body;
          ['keydown','keypress','keyup'].forEach(function(t){
            e.dispatchEvent(new KeyboardEvent(t,{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true}));
          });
          if(e.form && e.form.requestSubmit){ try{e.form.requestSubmit();}catch(x){} }
          return 'ok';})()
    """.trimIndent()
}

/** One step the agent can take on a page. */
sealed interface WebStep {
    data class Open(val url: String) : WebStep
    data class Tap(val ref: String) : WebStep
    data class TypeInto(val ref: String, val text: String) : WebStep
    data class ScrollBy(val dy: Int) : WebStep
    data object Enter : WebStep
    data object Back : WebStep
    data class Wait(val ms: Int) : WebStep
    data class Done(val message: String) : WebStep
    data class Stop(val reason: String) : WebStep

    val mutating: Boolean get() = this !is Done && this !is Stop && this !is Wait
}

/** The small grammar the model writes on the web section. Strict on purpose: an unclear line is skipped. */
object WebSteps {

    fun parse(raw: String): WebStep? {
        val line = raw.trim().trim('`').trim()
        if (line.isEmpty()) return null
        val lower = line.lowercase()
        val verb = lower.substringBefore(' ').substringBefore('(').trim()
        val rest = line.substring(verb.length).trim().trimStart(':').trim()
        return when (verb) {
            "open", "goto", "navigate" -> {
                val url = rest.trim('"', '\'', ' ')
                // A link that is not a page (mailto:, tel:, intent:) is kept as written, so the loop refuses it out
                // loud instead of turning it into an https address that cannot open.
                if (url.isEmpty()) null else WebStep.Open(if (isWebUrl(url)) normalizeUrl(url) else url)
            }
            "tap", "click" -> ref(rest)?.let { WebStep.Tap(it) }
            "type", "fill", "replace" -> {
                val id = ref(rest) ?: return null
                val text = quoted(rest.substringAfter('#').trim()) ?: return null
                WebStep.TypeInto(id, text)
            }
            "scroll" -> {
                val down = !lower.contains("up")
                val amount = rest.filter { it.isDigit() }.toIntOrNull() ?: 0
                WebStep.ScrollBy(if (down) (if (amount > 0) amount else 480) else -(if (amount > 0) amount else 480))
            }
            "enter", "submit", "press" -> WebStep.Enter
            "back", "goback" -> WebStep.Back
            "wait", "sleep" -> WebStep.Wait((rest.filter { it.isDigit() }.toIntOrNull() ?: 800).coerceIn(200, 5000))
            "done", "answer" -> WebStep.Done(quoted(rest) ?: rest)
            "stop", "stop_reason" -> WebStep.Stop(quoted(rest) ?: rest.ifEmpty { "no reason given" })
            else -> null
        }
    }

    /** A reference is a number, or a number inside a frame like "f2-7". */
    private fun ref(text: String): String? =
        Regex("#((?:f\\d{1,2}-)?\\d{1,4})").find(text)?.groupValues?.get(1)

    private fun quoted(text: String): String? {
        val first = text.indexOfFirst { it == '"' || it == '\'' }
        if (first < 0) return null
        val q = text[first]
        val end = text.indexOf(q, first + 1)
        return if (end > first) text.substring(first + 1, end) else null
    }

    /** The schemes that are a link but not a page: a mail app, a phone number, another app's own address. */
    private val OTHER_SCHEMES = listOf(
        "mailto:", "tel:", "sms:", "whatsapp:", "intent:", "market:", "javascript:", "data:", "file:",
        "content:", "geo:", "bitcoin:",
    )

    /** True when this address can be opened as a page. A bare "example.com" counts: it is a site, not a scheme. */
    fun isWebUrl(url: String): Boolean {
        val lower = url.trim().lowercase()
        if (lower.isEmpty()) return false
        return OTHER_SCHEMES.none { lower.startsWith(it) }
    }

    /** A bare "example.com" is a site, not a search: it gets https:// instead of failing as an unknown scheme. */
    fun normalizeUrl(url: String): String {
        val trimmed = url.trim()
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
        return "https://$trimmed"
    }
}

/** The words the model reads and the rules it must keep, in the language of the session. */
object WebPrompt {

    fun system(arabic: Boolean): String = if (arabic) """
        إنت وكيل تصفّح داخل تطبيق سيوفة على أندرويد. عندك متصفح مدمج، وإنت اللي بيشتغل عليه.
        كل رد منك لازم يكون أوامر قصيرة، سطر لكل أمر، ومفيش كلام تاني:
        open https://example.com
        tap #3
        type #5 "كلام"
        enter
        scroll down
        back
        wait 800
        done "الخلاصة اللي تتقال للمستخدم"
        stop "السبب لو مش قادر تكمل"
        قواعد: استخدم الأرقام اللي في الجدول بس. لو العنصر مش موجود اقرا الصفحة تاني بعد التحميل. متخترعش أرقام.
        متكتبش كلمة سر ولا تدخل بيانات دفع. لو الصفحة طلبت OTP أو بيانات بنك، قول stop والسبب.
        لما تخلص المهمة قول done بجملة واحدة واضحة.
    """.trimIndent() else """
        You are a web agent inside the Sayofa app on Android, driving the built-in browser.
        Every reply is short commands, one per line, nothing else:
        open https://example.com
        tap #3
        type #5 "text"
        enter
        scroll down
        back
        wait 800
        done "the one line the user should hear"
        stop "why you cannot continue"
        Rules: only use numbers from the table. If an element is missing, wait and read the page again. Never invent numbers.
        Never type a password or payment details. If the page asks for an OTP or bank data, stop and say why.
        When the task is finished, answer with done and one clear sentence.
    """.trimIndent()

    /**
     * One turn's prompt. [turnsLeft] is the count the loop has left: the last few turns say so, because a model that
     * is cut off by the limit never gets to say what it found, and the user hears "the step limit was reached".
     */
    fun turn(task: String, page: WebPage, lastNote: String, turn: Int, turnsLeft: Int = 0): String = buildString {
        append("TASK: ").append(task).append('\n')
        append("TURN: ").append(turn).append('\n')
        if (turnsLeft <= LAST_TURNS_WARNED) {
            append("TURNS LEFT: ")
            append(if (turnsLeft <= 0) "this is the last turn" else "$turnsLeft")
            append(" - finish with done and what you found, or stop and the reason, this turn.\n")
        }
        if (lastNote.isNotBlank()) append("LAST STEP: ").append(lastNote).append('\n')
        append('\n').append(page.describe())
    }

    /** How near the end of its turns the loop starts asking the model to wrap up. */
    const val LAST_TURNS_WARNED = 3
}

/**
 * A page that is still loading looks the same twice only by accident. Comparing two reads a moment apart is the
 * cheapest honest test of "settled", and it needs no network events from the WebView.
 */
object WebStability {
    fun same(a: WebPage, b: WebPage): Boolean =
        a.url == b.url && a.title == b.title &&
            a.elements.size == b.elements.size &&
            a.elements.firstOrNull()?.ref == b.elements.firstOrNull()?.ref &&
            a.elements.lastOrNull()?.ref == b.elements.lastOrNull()?.ref

    /** The note a step carries after the page was checked: proof it moved, or the truth that it did not. */
    fun note(before: WebPage, after: WebPage): String = when {
        before.url != after.url -> "page -> ${after.url.take(80)}"
        !same(before, after) -> "page changed (${before.elements.size} -> ${after.elements.size} elements)"
        else -> "page unchanged"
    }
}

/**
 * Going in circles: the same step, three turns running, on a page that never changed.
 *
 * The loop used to spend every one of its turns on a button that does nothing and then say "the step limit was
 * reached", which tells the user nothing. A scroll or a wait is left out on purpose: those repeat without the task
 * being stuck, and a long page is read by scrolling it.
 */
object WebLoop {
    const val REPEATS = 3

    /** Steps that are supposed to move the page. A scroll or a wait is not one of them. */
    fun counts(step: WebStep): Boolean = when (step) {
        is WebStep.Tap, is WebStep.TypeInto, is WebStep.Open, WebStep.Enter, WebStep.Back -> true
        else -> false
    }

    fun signature(step: WebStep): String = when (step) {
        is WebStep.Open -> "open ${step.url}"
        is WebStep.Tap -> "tap #${step.ref}"
        is WebStep.TypeInto -> "type #${step.ref} \"${step.text}\""
        is WebStep.ScrollBy -> "scroll ${step.dy}"
        WebStep.Enter -> "enter"
        WebStep.Back -> "back"
        is WebStep.Wait -> "wait ${step.ms}"
        is WebStep.Done -> "done"
        is WebStep.Stop -> "stop"
    }
}

/**
 * Counts the same step on the same page. One repeat is normal (a slow page), three is a loop, and the loop stops
 * with the truth instead of burning the rest of its turns.
 */
class Circles(private val limit: Int = WebLoop.REPEATS) {
    private var key = ""
    private var streak = 0

    /** How many times in a row the current step has been taken without the page moving. */
    val count: Int get() = streak

    /** True on the step that proves the task is going in circles. */
    fun record(step: WebStep, pageUrl: String, pageUnchanged: Boolean): Boolean {
        if (!WebLoop.counts(step) || !pageUnchanged) {
            key = ""
            streak = 0
            return false
        }
        val next = WebLoop.signature(step) + "@" + pageUrl
        if (next == key) streak++ else {
            key = next
            streak = 1
        }
        return streak >= limit
    }
}

/** Where a web task starts: the site it names, or a search for the task itself. */
object WebStart {
    private val SITE = Regex("(https?://\\S+|[a-z0-9-]+\\.(com|net|org|io|eg|dev|app)\\S*)", RegexOption.IGNORE_CASE)

    fun firstUrl(task: String): String {
        val site = SITE.find(task)?.value?.let { clean(it) }
        // A word that only looked like a site ("com." or "app.") is not one: the task becomes a search instead.
        return if (site != null && '.' in site.substringAfter("://", site))
            WebSteps.normalizeUrl(site)
        else "https://duckduckgo.com/?q=" + java.net.URLEncoder.encode(task, "UTF-8")
    }

    /** A site written in a sentence carries the sentence's punctuation: "افتح amazon.eg." is amazon.eg. */
    fun clean(site: String): String = site.trim().trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}', '\'', '"')
}

/**
 * The numbers a page shows, with the words around them.
 *
 * A shop's price is rarely in the first lines of the text, and a model reading only the opening paragraph answers
 * "I could not find a price" about a page that says the price twice. These are the snippets around the digits:
 * short, quoted, and only from what the page actually says.
 */
object PageDigest {

    /**
     * The words that decide whether a deal is good or a promise is real: shipping, fees, returns, warranty, taxes.
     * The first mention of each is quoted with the words around it, so a fee in small print reaches the model.
     */
    fun terms(text: String, max: Int = 4, width: Int = 60): List<String> {
        if (text.isBlank()) return emptyList()
        val flat = text.replace('\n', ' ').replace('\u00a0', ' ').replace(Regex("\\s+"), " ")
        val lower = flat.lowercase()
        val out = LinkedHashSet<String>()
        for (word in TERM_WORDS) {
            if (out.size >= max) break
            val at = lower.indexOf(word)
            if (at < 0) continue
            val start = (at - width).coerceAtLeast(0)
            val end = (at + word.length + width).coerceAtMost(flat.length - 1)
            val snippet = flat.substring(start, end + 1).trim()
            if (snippet.length < word.length + 3) continue
            if (out.any { it.contains(snippet) || snippet.contains(it) }) continue
            out += snippet
        }
        return out.toList()
    }

    /**
     * What stands between the agent and the page, when it is something only the user can pass.
     *
     * A sign-in wall, a captcha or a block page looks like an ordinary page to a model that is only reading text,
     * so it tries a few more steps and then fails for no stated reason. Naming the wall lets it stop with the truth.
     */
    fun hurdle(text: String, elements: List<WebElement>): String? {
        val lower = text.lowercase()
        val labels = elements.joinToString(" ") { it.label.lowercase() + " " + it.role.lowercase() }
        val both = lower + " " + labels
        if (CAPTCHA.any { it in both }) return "a captcha (only the user can pass it) - stop and say so"
        if (BLOCKED.any { it in both }) return "the site refused this request - stop and say so"
        val password = elements.any { it.role.contains("password") }
        if (password && SIGN_IN.any { it in both }) return "a sign-in wall (the user's own account) - stop and ask the user"
        return null
    }

    private val CAPTCHA = listOf("captcha", "recaptcha", "أنا لست روبوت", "أنا مش روبوت", "تحقق من أنك", "verify you are human")
    private val BLOCKED = listOf("access denied", "403 forbidden", "تم حظر", "غير مسموح بالدخول", "unusual traffic")
    private val SIGN_IN = listOf("sign in", "log in", "login", "تسجيل الدخول", "دخول", "كلمة المرور", "password")

    /** Arabic and English, both spellings where people write the same word two ways. */
    private val TERM_WORDS = listOf(
        "الشحن", "شحن", "التوصيل", "توصيل", "الإرجاع", "الارجاع", "إرجاع", "ارجاع", "استرجاع",
        "الضمان", "ضمان", "رسوم", "الرسوم", "مصاريف", "الشروط", "شروط", "الضرائب", "ضريبة", "جمارك",
        "shipping", "delivery", "returns", "return policy", "refund", "warranty", "fee", "fees",
        "terms", "tax", "vat", "customs", "installation",
    )

    /** Latin digits, Arabic-Indic (٠-٩) and Persian (۰-۹), with the separators people write between them. */
    private const val DIGIT = "[0-9\\u0660-\\u0669\\u06F0-\\u06F9]"
    private val NUMBER = Regex("$DIGIT[$DIGIT.,:\\u066b\\u066c]*$DIGIT|$DIGIT")

    /** Up to [max] snippets, each with [width] characters of context on both sides of the number. */
    fun numbers(text: String, max: Int = 5, width: Int = 45): List<String> {
        if (text.isBlank()) return emptyList()
        val flat = text.replace('\n', ' ').replace('\u00a0', ' ').replace(Regex("\\s+"), " ")
        val out = LinkedHashSet<String>()
        for (match in NUMBER.findAll(flat)) {
            val start = (match.range.first - width).coerceAtLeast(0)
            val end = (match.range.last + width).coerceAtMost(flat.length - 1)
            val snippet = flat.substring(start, end + 1).trim()
            if (snippet.length < 3) continue
            if (out.size >= max) break
            // A snippet already covered by one we kept adds nothing.
            if (out.any { it.contains(snippet) || snippet.contains(it) }) continue
            out += snippet
        }
        return out.toList()
    }
}
