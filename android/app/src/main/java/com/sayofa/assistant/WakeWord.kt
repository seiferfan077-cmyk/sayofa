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
         * Every phrase the spotter listens for, written in the model's own tokens. The model is an English BPE
         * model, so an Arabic phrase is spelled with the tokens that sound like it. A token that is not in
         * tokens.txt makes the library refuse the whole engine, so [Phrase] entries are checked by a test.
         */
        internal val PHRASES = listOf(
            // «يا سيوفة» — the original phrase, three spellings so a fast or drawn-out one still lands.
            Phrase("▁YOU A ▁S E Y O ▁FA"),
            Phrase("▁YOU A ▁S E Y O ▁FA H"),
            Phrase("▁YOU A ▁SO F Y A"),
            // «سيوفتي»
            Phrase("▁S E Y O F T I", threshold = 0.40f),
            // «سيوفه»
            Phrase("▁S E Y O ▁FA", threshold = 0.40f),
            // «سوفه» — short, so it needs a higher bar to avoid firing on ordinary speech.
            Phrase("▁SO ▁FA", score = 1.5f, threshold = 0.50f),
            // «سنوفه»
            Phrase("▁S E N O ▁FA", threshold = 0.40f),
            // «Hey sayofa» — the vocabulary has no ▁HEY, so "he" carries the same sound.
            Phrase("▁HE ▁S E Y O ▁FA"),
            // «Ok sayofa» — no ▁OK token either, so the two letters are spelled out.
            Phrase("▁O K ▁S E Y O ▁FA"),
        )

        /** One accepted phrase: the tokens, the boost it gets, and how sure the model has to be. */
        internal data class Phrase(val tokens: String, val score: Float = 2.0f, val threshold: Float = 0.35f)

        /** The model type spellings the library accepts for this model, in the order worth trying. */
        private val MODEL_TYPES = listOf("zipformer2", "")

        private const val KEYWORD_SCORE = 2.0f
        private const val KEYWORD_THRESHOLD = 0.35f

        /** The model files, with the exact byte count each one has in the APK. */
        private val MODEL_FILE_BYTES = linkedMapOf(
            "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx" to 4_000_908L,
            "decoder-epoch-12-avg-2-chunk-16-left-64.onnx" to 1_063_189L,
            "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx" to 163_380L,
            "tokens.txt" to 5_006L,
        )
        private val MODEL_FILES = MODEL_FILE_BYTES.keys.toList()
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

    /**
     * Copies the model out of assets once and checks it against the packaged file by size. A copy left behind
     * by an older install (wrong size) is replaced instead of being handed to the engine.
     */
    private fun ensureModelFiles(): Boolean = MODEL_FILE_BYTES.all { (name, bytes) ->
        val target = File(modelDir(), name)
        if (target.exists() && target.length() == bytes) return@all true
        target.delete()
        runCatching {
            context.assets.open("kws/$name").use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            target.length() == bytes
        }.getOrDefault(false)
    }

    /** The keywords file the spotter reads: each phrase, its boost, and its threshold. */
    private fun writeKeywordsFile(): File {
        val file = File(modelDir(), "keywords.txt")
        val body = PHRASES.joinToString("\n") { "${it.tokens} :${it.score} #${it.threshold}" }
        file.writeText(body + "\n")
        return file
    }

    private fun buildSpotter(): KeywordSpotter? {
        if (!ensureModelFiles()) {
            lastStatus = "ملفات كلمة التنبيه ناقصة على الجهاز"
            return null
        }
        var lastError: String? = null
        for (modelType in MODEL_TYPES) {
            val attempt = runCatching { createSpotter(modelType) }
            val engine = attempt.getOrNull()
            if (engine != null) return engine
            lastError = attempt.exceptionOrNull()?.message ?: "سبب غير معروف"
        }
        lastStatus = "نموذج كلمة التنبيه مشتغلش: $lastError"
        L.w(TAG, lastStatus)
        return null
    }

    private fun createSpotter(modelType: String): KeywordSpotter {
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
                modelType = modelType,
            ),
            keywordsFile = writeKeywordsFile().absolutePath,
            keywordsScore = KEYWORD_SCORE,
            keywordsThreshold = KEYWORD_THRESHOLD,
            numTrailingBlanks = 1,
            maxActivePaths = 4,
        )
        // The file overload, not the AssetManager one: the model lives in filesDir, and the asset overload
        // validates every path through AAssetManager, where an absolute path never resolves.
        return KeywordSpotter(config = config)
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
