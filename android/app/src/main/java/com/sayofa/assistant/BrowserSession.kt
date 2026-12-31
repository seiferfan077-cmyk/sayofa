package com.sayofa.assistant

import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * One browser the agent can drive, wherever it runs.
 *
 * The loop must never learn the difference between the phone's own WebView and a real Chromium on a server:
 * same page snapshot, same steps, same verification. Adding the cloud is then a second implementation, not a
 * second agent.
 */
interface BrowserSession {
    /** "local" for the phone's WebView, "cloud" for a browser on a server. */
    val kind: String

    /** Where the user can watch it, when the backend offers a live view. */
    fun liveViewUrl(): String? = null

    suspend fun open(url: String)
    suspend fun snapshot(): WebPage
    suspend fun click(ref: String): Boolean
    suspend fun type(ref: String, text: String): Boolean
    suspend fun scroll(dy: Int)
    suspend fun enter()
    suspend fun back()
    suspend fun settle(maxMs: Long = 6000)
    suspend fun close()
}

/** The phone's own WebView (Chromium), driven with injected JavaScript. Nothing leaves the device. */
class LocalWebSession(private val webView: WebView, private val onLoading: (Boolean) -> Unit = {}) : BrowserSession {
    override val kind = "local"

    override suspend fun open(url: String) {
        onLoading(true)
        withContext(Dispatchers.Main) { webView.loadUrl(url) }
    }

    override suspend fun snapshot(): WebPage = WebPage.fromJson(eval(WebScripts.SNAPSHOT))

    override suspend fun click(ref: String): Boolean = eval(WebScripts.click(ref)).contains("ok")

    override suspend fun type(ref: String, text: String): Boolean = eval(WebScripts.type(ref, text)).contains("ok")

    override suspend fun scroll(dy: Int) { eval(WebScripts.scroll(dy)) }

    override suspend fun enter() { eval(WebScripts.ENTER) }

    override suspend fun back() {
        withContext(Dispatchers.Main) { if (webView.canGoBack()) webView.goBack() }
    }

    override suspend fun settle(maxMs: Long) {
        kotlinx.coroutines.delay(350)
        var waited = 0L
        while (waited < maxMs) {
            val loading = withContext(Dispatchers.Main) { webView.progress < 100 }
            if (!loading) break
            kotlinx.coroutines.delay(150)
            waited += 150
        }
        kotlinx.coroutines.delay(150)
    }

    override suspend fun close() {
        withContext(Dispatchers.Main) { runCatching { webView.stopLoading() } }
    }

    private suspend fun eval(script: String): String = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            runCatching { webView.evaluateJavascript(script) { cont.resume(it.orEmpty()) } }
                .onFailure { cont.resume("") }
        }
    }
}

/** The cloud providers the app can talk to, each with its own key from the user. */
enum class CloudBrowserProvider(val id: String, val label: String) {
    HYPERBROWSER("hyperbrowser", "Hyperbrowser"),
    BROWSERBASE("browserbase", "Browserbase");

    companion object {
        fun of(id: String?): CloudBrowserProvider =
            entries.firstOrNull { it.id == id } ?: HYPERBROWSER
    }
}

/**
 * The requests each provider needs, kept as plain strings so they can be tested without a network.
 * Hyperbrowser: POST /api/session with x-api-key, answers with wsEndpoint + liveUrl, stop with PUT /session/{id}/stop.
 * Browserbase: POST /v1/sessions with x-bb-api-key, answers with connectUrl for CDP, stop with POST /v1/sessions/{id}.
 */
object CloudBrowserApi {
    const val HYPERBROWSER_BASE = "https://api.hyperbrowser.ai"
    const val BROWSERBASE_BASE = "https://api.browserbase.com"

    fun createUrl(provider: CloudBrowserProvider): String = when (provider) {
        CloudBrowserProvider.HYPERBROWSER -> "$HYPERBROWSER_BASE/api/session"
        CloudBrowserProvider.BROWSERBASE -> "$BROWSERBASE_BASE/v1/sessions"
    }

    fun stopUrl(provider: CloudBrowserProvider, sessionId: String): String = when (provider) {
        CloudBrowserProvider.HYPERBROWSER -> "$HYPERBROWSER_BASE/api/session/$sessionId/stop"
        CloudBrowserProvider.BROWSERBASE -> "$BROWSERBASE_BASE/v1/sessions/$sessionId"
    }

    fun stopMethod(provider: CloudBrowserProvider): String = when (provider) {
        CloudBrowserProvider.HYPERBROWSER -> "PUT"
        CloudBrowserProvider.BROWSERBASE -> "POST"
    }

    fun authHeader(provider: CloudBrowserProvider): String = when (provider) {
        CloudBrowserProvider.HYPERBROWSER -> "x-api-key"
        CloudBrowserProvider.BROWSERBASE -> "x-bb-api-key"
    }

    /** A phone-sized window, so a page lays out the way it does for the user. */
    fun createBody(provider: CloudBrowserProvider): String = when (provider) {
        CloudBrowserProvider.HYPERBROWSER -> JSONObject()
            .put("screen", JSONObject().put("width", 1280).put("height", 800))
            .put("timeoutMinutes", 10)
            .put("acceptCookies", false)
            .toString()
        CloudBrowserProvider.BROWSERBASE -> JSONObject()
            .put("projectId", JSONObject.NULL)
            .toString()
    }

    /** The CDP WebSocket from a create response. Browserbase puts it in connectUrl, Hyperbrowser in wsEndpoint. */
    fun wsFrom(provider: CloudBrowserProvider, json: JSONObject): String? = when (provider) {
        CloudBrowserProvider.HYPERBROWSER -> json.optString("wsEndpoint").takeIf { it.startsWith("ws") }
        CloudBrowserProvider.BROWSERBASE -> json.optString("connectUrl").takeIf { it.startsWith("ws") }
            ?: json.optString("wsUrl").takeIf { it.startsWith("ws") }
    }

    fun sessionIdFrom(json: JSONObject): String? =
        json.optString("id").ifEmpty { json.optString("sessionId") }.takeIf { it.isNotBlank() }

    fun liveFrom(provider: CloudBrowserProvider, json: JSONObject): String? = when (provider) {
        CloudBrowserProvider.HYPERBROWSER -> json.optString("liveUrl").takeIf { it.startsWith("http") }
        CloudBrowserProvider.BROWSERBASE -> json.optString("debuggerFullscreenUrl").takeIf { it.startsWith("http") }
    }

    /**
     * What to tell the user when a provider refuses. A refused key is not the same as a provider that is down, and
     * the user can only act on the first one, so the two are kept apart.
     */
    fun failureText(code: Int, arabic: Boolean): String = when {
        code == 401 || code == 403 -> if (arabic) "المزوّد رفض المفتاح ($code)" else "the provider rejected the key ($code)"
        code == 402 || code == 429 -> if (arabic) "المزوّد رافض الشغل دلوقتي ($code)" else "the provider is refusing work now ($code)"
        code >= 500 -> if (arabic) "المزوّد عنده مشكلة دلوقتي ($code)" else "the provider is having a problem ($code)"
        code == 0 -> if (arabic) "مفيش اتصال بالمزوّد" else "no connection to the provider"
        else -> if (arabic) "المزوّد مش راضي يفتح ($code)" else "the provider would not open a session ($code)"
    }

    /** `Runtime.evaluate` answers with result.result.value; the page script returns a JSON string there. */
    fun evaluatedString(cdpResult: JSONObject): String? =
        cdpResult.optJSONObject("result")?.optJSONObject("result")?.optString("value")
}

/**
 * A real Chromium on a server, driven over the Chrome DevTools Protocol.
 *
 * The page work is the same JavaScript the local session uses, so a step that works on the phone works here.
 * The session is created with the user's own key and stopped when the task ends: an idle session keeps costing.
 */
class CloudBrowserSession(
    private val provider: CloudBrowserProvider,
    private val apiKey: String,
    private val http: OkHttpClient = Http.cloud,
) : BrowserSession {
    override val kind = "cloud"

    private var sessionId: String? = null
    private var liveUrl: String? = null
    private var cdp: CdpClient? = null

    /** Why the last connect failed, as an HTTP code: 0 when there was no answer at all. */
    var lastError: Int = 0
        private set

    override fun liveViewUrl(): String? = liveUrl

    /** Opens a session and connects the protocol socket. Returns false when the provider refused. */
    suspend fun connect(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val body = CloudBrowserApi.createBody(provider).toRequestBody(JSON)
            val req = Request.Builder()
                .url(CloudBrowserApi.createUrl(provider))
                .header(CloudBrowserApi.authHeader(provider), apiKey)
                .post(body)
                .build()
            http.newCall(req).execute().use { res ->
                val text = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    lastError = res.code
                    L.w("Sayofa", "cloud browser refused: HTTP ${res.code} ${text.take(200)}")
                    return@withContext false
                }
                val json = JSONObject(text)
                sessionId = CloudBrowserApi.sessionIdFrom(json)
                liveUrl = CloudBrowserApi.liveFrom(provider, json)
                val ws = CloudBrowserApi.wsFrom(provider, json)
                if (ws == null) {
                    // The provider made a session but gave no way to drive it: stop it now, do not leave it billing.
                    stopSession()
                    return@withContext false
                }
                val client = CdpClient(ws)
                cdp = client
                client.awaitOpen()
                if (!client.isOpen) {
                    L.w("Sayofa", "cloud browser socket did not open: stopping the session")
                    client.close()
                    cdp = null
                    stopSession()
                    return@withContext false
                }
            }
            true
        }.getOrElse {
            L.w("Sayofa", "cloud browser failed: ${it.message}")
            false
        }
    }

    override suspend fun open(url: String) {
        cdp?.call("Page.navigate", JSONObject().put("url", url))
    }

    override suspend fun snapshot(): WebPage =
        WebPage.fromJson(CloudBrowserApi.evaluatedString(cdp?.call("Runtime.evaluate", evalParams(WebScripts.SNAPSHOT)) ?: JSONObject()))

    override suspend fun click(ref: String): Boolean =
        CloudBrowserApi.evaluatedString(cdp?.call("Runtime.evaluate", evalParams(WebScripts.click(ref))) ?: JSONObject())
            ?.contains("ok") == true

    override suspend fun type(ref: String, text: String): Boolean =
        CloudBrowserApi.evaluatedString(cdp?.call("Runtime.evaluate", evalParams(WebScripts.type(ref, text))) ?: JSONObject())
            ?.contains("ok") == true

    override suspend fun scroll(dy: Int) {
        cdp?.call("Runtime.evaluate", evalParams(WebScripts.scroll(dy)))
    }

    override suspend fun enter() {
        cdp?.call("Runtime.evaluate", evalParams(WebScripts.ENTER))
    }

    override suspend fun back() {
        cdp?.call("Runtime.evaluate", evalParams("history.back(); 'ok'"))
    }

    override suspend fun settle(maxMs: Long) {
        kotlinx.coroutines.delay(500)
        var waited = 0L
        while (waited < maxMs) {
            val state = cdp?.call("Runtime.evaluate", evalParams("document.readyState"))?.let { CloudBrowserApi.evaluatedString(it) }
            if (state == "complete") break
            kotlinx.coroutines.delay(200)
            waited += 200
        }
        kotlinx.coroutines.delay(200)
    }

    override suspend fun close() {
        runCatching { cdp?.close() }
        cdp = null
        stopSession()
    }

    /**
     * Stops the cloud session. Tried twice: a stop that silently failed keeps charging the user's key, so it is
     * worth one more request before giving up and writing it in the log.
     */
    private suspend fun stopSession() {
        val id = sessionId ?: return
        sessionId = null
        withContext(Dispatchers.IO) {
            var stopped = false
            repeat(2) { attempt ->
                if (stopped) return@repeat
                stopped = runCatching {
                    val req = Request.Builder()
                        .url(CloudBrowserApi.stopUrl(provider, id))
                        .header(CloudBrowserApi.authHeader(provider), apiKey)
                        .method(CloudBrowserApi.stopMethod(provider), ByteArray(0).toRequestBody(JSON))
                        .build()
                    http.newCall(req).execute().use { it.isSuccessful }
                }.getOrDefault(false)
                if (!stopped && attempt == 0) kotlinx.coroutines.delay(400)
            }
            if (!stopped) L.w("Sayofa", "cloud browser session $id could not be stopped; it will end by its own timeout")
        }
    }

    private fun evalParams(script: String) = JSONObject()
        .put("expression", script)
        .put("returnByValue", true)
        .put("awaitPromise", false)

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}

/**
 * The smallest possible CDP client: send a method, wait for the answer with the same id.
 * DevTools events are ignored, because the agent reads the page itself instead of listening to the protocol.
 */
class CdpClient(private val wsUrl: String) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private var socket: WebSocket? = null
    @Volatile private var opened = false
    private var nextId = 1

    /** True only after the server accepted the connection: a socket object alone proves nothing. */
    val isOpen: Boolean get() = opened
    private val waiting = ConcurrentHashMap<Int, (JSONObject?) -> Unit>()

    suspend fun awaitOpen() = suspendCancellableCoroutine<Unit> { cont ->
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened = true
                if (cont.isActive) cont.resume(Unit)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val obj = runCatching { JSONObject(text) }.getOrNull() ?: return
                val id = obj.optInt("id", -1)
                waiting.remove(id)?.invoke(obj)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                opened = false
                if (cont.isActive) cont.resume(Unit)
                waiting.values.forEach { runCatching { it(null) } }
                waiting.clear()
            }
        }
        socket = client.newWebSocket(Request.Builder().url(wsUrl).build(), listener)
    }

    /** Sends a method and returns its answer, or an empty object when the socket is gone. */
    suspend fun call(method: String, params: JSONObject): JSONObject {
        val ws = socket ?: return JSONObject()
        val id = synchronized(this) { nextId++ }
        val payload = JSONObject().put("id", id).put("method", method).put("params", params).toString()
        val answer = suspendCancellableCoroutine { cont ->
            waiting[id] = { obj -> if (cont.isActive) cont.resume(obj ?: JSONObject()) }
            if (!ws.send(payload)) waiting.remove(id)?.invoke(JSONObject())
        }
        return answer
    }

    fun close() {
        opened = false
        runCatching { socket?.close(1000, "done") }
        socket = null
        waiting.clear()
    }
}
