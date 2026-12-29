package com.sayofa.assistant

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File

/**
 * The wake word «يا سيوفة», detected on the phone with no network.
 *
 * It runs the same keyword-spotting model our previous app used (sherpa-onnx, Apache-2.0, ONNX Runtime linked
 * inside the library): the model listens for the Arabic phrase itself, not for an English stand-in, so what the
 * screen says is what the phone actually hears.
 *
 * The model files and the token list live in assets/kws and are copied once to filesDir, because the library
 * opens file paths rather than assets.
 */
class WakeWord(private val context: Context, private val onWake: () -> Unit) {

    companion object {
        private const val TAG = "SayofaWake"
        private const val SAMPLE_RATE = 16000
        private const val CHUNK_SAMPLES = 1600            // 100 ms of audio per read
        private const val MAX_FAILED_READS = 50           // about five seconds of silence from the microphone
        private const val MAX_RECOVERIES = 3
        private const val COOLDOWN_MS = 1200L

        /**
         * «يا سيوفة» in the model's own tokens. Three spellings of the same phrase, so a fast or a drawn-out
         * «يا سيوفا» both land.
         */
        private val KEYWORD_LINES = listOf(
            "▁YOU A ▁S E Y O ▁FA",
            "▁YOU A ▁S E Y O ▁FA H",
            "▁YOU A ▁SO F Y A",
        )
        private const val KEYWORD_SCORE = 2.0f
        private const val KEYWORD_THRESHOLD = 0.35f

        private val MODEL_FILES = listOf(
            "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "decoder-epoch-12-avg-2-chunk-16-left-64.onnx",
            "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "tokens.txt",
        )
    }

    private val main = Handler(Looper.getMainLooper())
    private var spotter: KeywordSpotter? = null
    private var record: AudioRecord? = null
    private var worker: Thread? = null
    @Volatile private var running = false
    @Volatile private var released = false
    private var lastTriggerAt = 0L
    @Volatile private var lastStatus = ""

    val active get() = running
    /** Why listening is off, when it is off for a reason worth showing. */
    val status get() = lastStatus

    private fun modelDir(): File = File(context.filesDir, "kws").apply { mkdirs() }

    /** Copies the model out of assets once; returns false when a file is missing. */
    private fun ensureModelFiles(): Boolean = MODEL_FILES.all { name ->
        val target = File(modelDir(), name)
        if (target.exists() && target.length() > 0) return@all true
        runCatching {
            context.assets.open("kws/$name").use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
        }.isSuccess
    }

    /** The keywords file the spotter reads: the phrase, its boost, and its threshold. */
    private fun writeKeywordsFile(): File {
        val file = File(modelDir(), "keywords.txt")
        val body = KEYWORD_LINES.joinToString("\n") { "$it :$KEYWORD_SCORE #$KEYWORD_THRESHOLD" }
        file.writeText(body + "\n")
        return file
    }

    private fun buildSpotter(): KeywordSpotter? = runCatching {
        if (!ensureModelFiles()) {
            lastStatus = "ملفات كلمة التنبيه ناقصة على الجهاز"
            return null
        }
        val config = KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = File(modelDir(), MODEL_FILES[0]).absolutePath,
                    decoder = File(modelDir(), MODEL_FILES[1]).absolutePath,
                    joiner = File(modelDir(), MODEL_FILES[2]).absolutePath,
                ),
                tokens = File(modelDir(), MODEL_FILES[3]).absolutePath,
                numThreads = 1,
                modelType = "zipformer2",
            ),
            keywordsFile = writeKeywordsFile().absolutePath,
            keywordsScore = KEYWORD_SCORE,
            keywordsThreshold = KEYWORD_THRESHOLD,
            numTrailingBlanks = 1,
            maxActivePaths = 4,
        )
        KeywordSpotter(context.assets, config)
    }.getOrElse { error ->
        lastStatus = "نموذج كلمة التنبيه مشتغلش: ${error.message ?: "سبب غير معروف"}"
        L.w(TAG, lastStatus)
        null
    }

    /** Starts listening. Returns false when it could not start, so the caller never claims it is listening. */
    @Synchronized
    fun start(): Boolean {
        if (released) return false
        if (running) return true
        val engine = spotter ?: buildSpotter() ?: return false
        spotter = engine
        val created = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(
                    AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT),
                    CHUNK_SAMPLES * 2 * 4,
                ),
            )
        }.getOrNull()
        if (created == null) {
            lastStatus = "الميكروفون مش متاح لكلمة التنبيه"
            return false
        }
        record = created
        running = true
        lastStatus = ""
        worker = Thread({ pump(created, engine) }, "Sayofa-WakeKeyword").apply {
            priority = Thread.NORM_PRIORITY - 1
            start()
        }
        return true
    }

    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        val t = worker
        worker = null
        runCatching { record?.stop() }
        runCatching { record?.release() }
        record = null
        if (t != null && t !== Thread.currentThread()) runCatching { t.join(450) }
    }

    @Synchronized
    fun release() {
        released = true
        stop()
        runCatching { spotter?.release() }
        spotter = null
    }

    fun chime() {
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 65)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP, 95)
            main.postDelayed({ runCatching { tg.release() } }, 240)
        }
    }

    /** A call holds the microphone; reading during one is what makes a wake word die quietly. */
    private fun inCall(): Boolean = runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION
    }.getOrDefault(false)

    /** Opens a fresh AudioRecord and starts it. Null when the microphone will not start. */
    private fun openRecorder(): AudioRecord? {
        val created = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(
                    AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT),
                    CHUNK_SAMPLES * 2 * 4,
                ),
            )
        }.getOrNull() ?: return null
        val started = runCatching { created.startRecording() }.isSuccess &&
            created.recordingState == AudioRecord.RECORDSTATE_RECORDING
        if (!started) {
            runCatching { created.release() }
            return null
        }
        return created
    }

    private fun pump(recorder: AudioRecord, engine: KeywordSpotter) {
        val stream = runCatching { engine.createStream() }.getOrNull()
        if (stream == null) {
            running = false
            lastStatus = "الاستماع وقف: النموذج مارضيش يفتح مسار صوت"
            return
        }
        var current = recorder
        if (current.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            runCatching { current.release() }
            current = openRecorder() ?: run {
                running = false
                lastStatus = "الاستماع وقف: الميكروفون مارضيش يبدأ تسجيل"
                runCatching { stream.release() }
                return
            }
            this.record = current
        }
        val buffer = ShortArray(CHUNK_SAMPLES)
        val floats = FloatArray(CHUNK_SAMPLES)
        var failedReads = 0
        var recoveries = 0
        while (running) {
            // During a call the microphone belongs to the call. Wait it out instead of failing.
            if (inCall()) {
                failedReads = 0
                Thread.sleep(250L)
                continue
            }
            val read = runCatching { current.read(buffer, 0, buffer.size) }.getOrDefault(0)
            if (read <= 0) {
                failedReads++
                if (failedReads >= MAX_FAILED_READS) {
                    // The microphone was taken (another app, a permission change, a call ending badly).
                    // Reopen it instead of giving up: a wake word that dies on its own is worse than none.
                    failedReads = 0
                    recoveries++
                    if (recoveries > MAX_RECOVERIES) {
                        running = false
                        lastStatus = "الاستماع وقف: الميكروفون مش بيرجّع صوت بعد $MAX_RECOVERIES محاولات"
                        break
                    }
                    lastStatus = "بتحاول تشغّل الميكروفون تاني ($recoveries)"
                    runCatching { current.stop() }
                    runCatching { current.release() }
                    Thread.sleep(400L * recoveries)
                    val again = openRecorder()
                    if (again == null) continue
                    current = again
                    this.record = again
                    runCatching { engine.reset(stream) }
                    lastStatus = ""
                    continue
                }
                Thread.sleep(20L)
                continue
            }
            failedReads = 0
            recoveries = 0
            for (i in 0 until read) floats[i] = buffer[i] / 32768.0f
            val detected = runCatching {
                stream.acceptWaveform(floats.copyOf(read), SAMPLE_RATE)
                while (engine.isReady(stream)) engine.decode(stream)
                val result = engine.getResult(stream)
                if (result.keyword.isNotBlank()) {
                    engine.reset(stream)
                    true
                } else false
            }.getOrDefault(false)
            if (detected) fire()
        }
        runCatching { current.release() }
        runCatching { stream.release() }
    }

    /** One trigger per cooldown window, so a long «يا سيوفة» does not start the session twice. */
    private fun fire() {
        val now = SystemClock.uptimeMillis()
        if (now - lastTriggerAt < COOLDOWN_MS) return
        lastTriggerAt = now
        main.post { runCatching { onWake() } }
    }

    /** Feeds a 16 kHz mono 16-bit PCM file through the same spotter and reports what it heard. */
    fun testPcmFile(path: String): String {
        val engine = spotter ?: buildSpotter() ?: return "keyword model did not load: $lastStatus"
        val file = File(path)
        if (!file.exists()) return "file missing: $path"
        val stream = runCatching { engine.createStream() }.getOrElse { return "stream failed: ${it.message}" }
        val bytes = file.readBytes()
        val samples = ShortArray(bytes.size / 2)
        for (i in samples.indices) {
            val lo = bytes[i * 2].toInt() and 0xFF
            val hi = bytes[i * 2 + 1].toInt()
            samples[i] = ((hi shl 8) or lo).toShort()
        }
        val floats = FloatArray(samples.size) { samples[it] / 32768.0f }
        var hits = 0
        var pos = 0
        while (pos < floats.size) {
            val end = minOf(pos + CHUNK_SAMPLES, floats.size)
            runCatching {
                stream.acceptWaveform(floats.copyOfRange(pos, end), SAMPLE_RATE)
                while (engine.isReady(stream)) engine.decode(stream)
                if (engine.getResult(stream).keyword.isNotBlank()) {
                    hits++
                    engine.reset(stream)
                }
            }
            pos = end
        }
        runCatching { stream.release() }
        return "keyword hits=$hits in ${floats.size / SAMPLE_RATE.toFloat()}s"
    }
}
