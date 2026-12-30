package com.sayofa.assistant

import org.json.JSONArray
import org.json.JSONObject

/** One thing on the page the agent can point at. [id] is the number it sees and says back. */
class WebElement(val id: Int, val role: String, val label: String, val value: String)

/** What the page looks like right now: where we are, what it says, and what can be touched. */
class WebPage(
    val url: String,
    val title: String,
    val text: String,
    val elements: List<WebElement>,
) {
    /** The table the model reads. Same shape as the phone's own screen table, so one prompt style covers both. */
    fun describe(limit: Int = 90): String = buildString {
        append("URL: ").append(url.ifEmpty { "-" }).append('\n')
        append("TITLE: ").append(title.ifEmpty { "-" }).append('\n')
        if (text.isNotBlank()) append("TEXT: ").append(text.take(900).replace('\n', ' ')).append('\n')
        append("ELEMENTS:\n")
        elements.take(limit).forEach { e ->
            append('#').append(e.id).append(' ').append(e.role)
            if (e.label.isNotEmpty()) append(' ').append(Observation.quote(e.label))
            if (e.value.isNotEmpty()) append(" = ").append(Observation.quote(e.value))
            append('\n')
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
                    id = o.optInt("id", i + 1),
                    role = o.optString("role").take(24),
                    label = o.optString("label").take(80),
                    value = o.optString("value").take(60),
                )
            }
            return WebPage(
                url = obj.optString("url").take(300),
                title = obj.optString("title").take(160),
                text = obj.optString("text").take(1200),
                elements = elements,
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
            var out=[]; var n=0;
            var all=document.querySelectorAll('a,button,input,textarea,select,[role=button],[role=link],[role=tab],[onclick]');
            for (var i=0;i<all.length && out.length<120;i++){
              var e=all[i]; var r=e.getBoundingClientRect();
              if(!r || r.width<4 || r.height<4) continue;
              if(r.bottom<-40 || r.top>window.innerHeight*4) continue;
              if(e.type==='hidden') continue;
              n++;
              try { e.setAttribute('data-sayofa-id', String(n)); } catch(x) { continue; }
              var label=(e.innerText||e.value||e.getAttribute('aria-label')||e.getAttribute('placeholder')||e.getAttribute('title')||e.getAttribute('name')||'').replace(/\s+/g,' ').trim().slice(0,80);
              var role=e.tagName.toLowerCase(); if(e.type) role+=':'+e.type;
              var val=(e.value||'').replace(/\s+/g,' ').trim().slice(0,60);
              out.push({id:n,role:role,label:label,value:val});
            }
            var body=document.body?document.body.innerText:'';
            return JSON.stringify({url:location.href,title:document.title,text:(body||'').slice(0,1200),elements:out});
          } catch(err) { return JSON.stringify({url:location.href,title:document.title,text:'',elements:[]}); }
        })()
    """.trimIndent()

    private fun find(id: Int) = "document.querySelector('[data-sayofa-id=\"$id\"]')"

    fun click(id: Int) = """
        (function(){var e=${find(id)}; if(!e) return 'missing'; try{e.scrollIntoView({block:'center'});}catch(x){} e.click(); return 'ok';})()
    """.trimIndent()

    /** Fills a field the way a person does: the value, then the events the page listens for. */
    fun type(id: Int, text: String) = """
        (function(){var e=${find(id)}; if(!e) return 'missing'; e.focus();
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
    data class Tap(val id: Int) : WebStep
    data class TypeInto(val id: Int, val text: String) : WebStep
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
                if (url.isEmpty()) null else WebStep.Open(normalizeUrl(url))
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

    private fun ref(text: String): Int? = Regex("#(\\d{1,4})").find(text)?.groupValues?.get(1)?.toIntOrNull()

    private fun quoted(text: String): String? {
        val first = text.indexOfFirst { it == '"' || it == '\'' }
        if (first < 0) return null
        val q = text[first]
        val end = text.indexOf(q, first + 1)
        return if (end > first) text.substring(first + 1, end) else null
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

    fun turn(task: String, page: WebPage, lastNote: String, turn: Int): String = buildString {
        append("TASK: ").append(task).append('\n')
        append("TURN: ").append(turn).append('\n')
        if (lastNote.isNotBlank()) append("LAST STEP: ").append(lastNote).append('\n')
        append('\n').append(page.describe())
    }
}
