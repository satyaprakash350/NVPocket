package io.sp.nvpocket

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import android.widget.Toast
import com.chaquo.python.Python
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/**
 * The Android speech engine, as a first-class synthesizer rather than a fallback.
 *
 * The engine is not fixed any more: every engine installed on the phone can be listed, every
 * voice of every engine can be listed with its language, and the user's choice is applied and
 * kept. That is what lets a phone with a better engine, Eloquence included, speak with it
 * instead of eSpeak NG.
 *
 * The class never trusts the engine: a stopped or uninitialised engine accepts nothing and
 * reports no error, so every failed write is checked and the engine is rebuilt when it is dead.
 */
class SpeechController(appContext: Context) {

    private class Utterance(val text: String, val flush: Boolean, val id: String)

    private val context = appContext.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null

    @Volatile
    private var enginePackage: String? = null

    @Volatile
    private var voiceName: String = ""

    @Volatile
    private var languageTag: String = ""

    private var initGeneration = 0
    private var recoveryAttempts = 0
    private var lastRecoveryAt = 0L

    @Volatile
    private var ready = false

    @Volatile
    private var speechRate = 1.0f

    @Volatile
    private var speechPitch = 1.0f

    @Volatile
    private var speechVolume = 1.0f

    /** True while the reader must stay silent, which is what a covered proximity sensor means. */
    @Volatile
    private var muted = false

    @Volatile
    private var recovering = false

    @Volatile
    private var released = false

    private val pending = ArrayDeque<Utterance>()
    private val pendingLock = Any()

    /**
     * Utterances handed to the engine and not yet reported finished, with the time each was last
     * heard from.
     *
     * A subscription engine can stop reporting progress in the middle of an utterance: the
     * licence check runs, the engine pauses, and no callback ever arrives. NVDA's speech manager
     * waits for the index of that utterance before it releases the next one, so without this the
     * reader goes quiet until something else interrupts it. The watchdog answers for an utterance
     * that has gone silent for too long.
     */
    private val outstanding = HashMap<String, Long>()
    private val outstandingLock = Any()
    private var watchdogStarted = false

    // The words of each utterance the engine has not finished, so a failed phrase can be repeated
    // rather than lost. Bounded by the same map's lifetime: an entry is removed when the utterance
    // ends, fails or is retried.
    private val utteranceText = HashMap<String, String>()
    private val utteranceTextLock = Any()
    private val outputRetried = HashSet<String>()

    private val progressListener = object : UtteranceProgressListener() {

        override fun onStart(utteranceId: String?) {
            val id = utteranceId.orEmpty()
            DiagnosticLog.add("SPEECH start id=$id")
            // A repeated phrase that reaches the output is the proof the -5 retry worked, and the
            // log is the only place the user could ever see it.
            if (isOutputRetry(id)) {
                DiagnosticLog.add("SPEECH retry reached the audio output id=$id")
            }
            noteProgress(id)
        }

        override fun onDone(utteranceId: String?) {
            val id = utteranceId.orEmpty()
            DiagnosticLog.add("SPEECH done id=$id")
            if (isOutputRetry(id)) {
                DiagnosticLog.add("SPEECH retry finished id=$id")
            }
            forgetText(id)
            clearOutputRetry(id)
            clearOutstanding(id)
            notifyPythonDone(id)
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            DiagnosticLog.add("SPEECH stopped id=" + utteranceId.orEmpty() + " interrupted=" + interrupted)
            forgetText(utteranceId.orEmpty())
            clearOutstanding(utteranceId.orEmpty())
            notifyPythonDone(utteranceId.orEmpty())
        }

        @Suppress("DEPRECATION")
        override fun onError(utteranceId: String?) {
            DiagnosticLog.add("SPEECH onError id=$utteranceId")
            forgetText(utteranceId.orEmpty())
            clearOutstanding(utteranceId.orEmpty())
            notifyPythonDone(utteranceId.orEmpty())
            requestRecovery()
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            val id = utteranceId.orEmpty()
            DiagnosticLog.add("SPEECH onError id=$id code=$errorCode")
            val text = forgetText(id)
            clearOutstanding(id)
            // -5 is ERROR_OUTPUT: the engine made the words but could not write them to the audio
            // output, which is what the first phrase after boot hits when the audio route is not up
            // yet. Rebuilding the engine for that throws away a working engine and loses the
            // phrase with it, so the same phrase is spoken once more after a short delay instead.
            if (errorCode == TextToSpeech.ERROR_OUTPUT && text != null && markOutputRetry(id)) {
                DiagnosticLog.add("SPEECH output failure, repeating the phrase once")
                mainHandler.postDelayed({ speak(text, true, id) }, OUTPUT_RETRY_MS)
                return
            }
            notifyPythonDone(id)
            requestRecovery()
        }
    }

    private fun notifyPythonDone(utteranceId: String) {
        if (utteranceId.isEmpty()) return
        try {
            Python.getInstance().getModule("reader").callAttr("on_speech_done", utteranceId)
        } catch (ignored: Throwable) {
        }
    }

    /** The words of an utterance, kept only until it ends, so a failed phrase can be repeated. */
    private fun rememberText(utteranceId: String, text: String) {
        if (utteranceId.isEmpty()) return
        synchronized(utteranceTextLock) {
            if (utteranceText.size > MAX_REMEMBERED_UTTERANCES) utteranceText.clear()
            utteranceText[utteranceId] = text
        }
    }

    private fun forgetText(utteranceId: String): String? {
        if (utteranceId.isEmpty()) return null
        return synchronized(utteranceTextLock) { utteranceText.remove(utteranceId) }
    }

    /**
     * True the first time only, so a phrase is repeated once and never in a loop. The mark is
     * cleared when the utterance finishes, which is the only way it can be repeated again.
     */
    private fun markOutputRetry(utteranceId: String): Boolean =
        synchronized(utteranceTextLock) { outputRetried.add(utteranceId) }

    /** True while this utterance is the repeat of one that failed with -5. */
    private fun isOutputRetry(utteranceId: String): Boolean =
        utteranceId.isNotEmpty() && synchronized(utteranceTextLock) { outputRetried.contains(utteranceId) }

    private fun clearOutputRetry(utteranceId: String) {
        synchronized(utteranceTextLock) { outputRetried.remove(utteranceId) }
    }

    fun attach(onReady: () -> Unit) {
        startWatchdog()
        createEngine(enginePackage, onReady)
    }

    /** Remember that an utterance is in the engine's hands, so the watchdog can watch it. */
    private fun noteProgress(utteranceId: String) {
        if (utteranceId.isEmpty()) return
        synchronized(outstandingLock) {
            outstanding[utteranceId] = SystemClock.elapsedRealtime()
        }
    }

    private fun clearOutstanding(utteranceId: String) {
        if (utteranceId.isEmpty()) return
        synchronized(outstandingLock) {
            outstanding.remove(utteranceId)
        }
    }

    /**
     * Release NVDA's queue when an utterance has gone silent for longer than any real sentence
     * takes. The notification is the same one a finished utterance sends, and Python ignores a
     * second one for the same id, so a late callback after this is harmless.
     */
    private fun startWatchdog() {
        if (watchdogStarted) return
        watchdogStarted = true
        val tick = object : Runnable {
            override fun run() {
                val now = SystemClock.elapsedRealtime()
                val silent = ArrayList<String>()
                synchronized(outstandingLock) {
                    val iterator = outstanding.entries.iterator()
                    while (iterator.hasNext()) {
                        val entry = iterator.next()
                        if (now - entry.value > MAX_UTTERANCE_MS) {
                            silent.add(entry.key)
                            iterator.remove()
                        }
                    }
                }
                for (id in silent) {
                    DiagnosticLog.add("SPEECH no progress from the engine for " + id + ", moving on")
                    notifyPythonDone(id)
                }
                if (!released) mainHandler.postDelayed(this, WATCHDOG_TICK_MS)
            }
        }
        mainHandler.postDelayed(tick, WATCHDOG_TICK_MS)
    }

    private fun createEngine(packageName: String?, onReady: () -> Unit) {
        val generation = ++initGeneration
        enginePackage = packageName

        val listener = TextToSpeech.OnInitListener { status ->
            mainHandler.post { onEngineInit(generation, packageName, status, onReady) }
        }

        tts = if (packageName == null) {
            TextToSpeech(context, listener)
        } else {
            TextToSpeech(context, listener, packageName)
        }
    }

    private fun onEngineInit(
        generation: Int,
        packageName: String?,
        status: Int,
        onReady: () -> Unit
    ) {
        if (generation != initGeneration || released) return

        if (status != TextToSpeech.SUCCESS) {
            Log.e(TAG, "TTS init FAILED, status=$status, engine=${packageName ?: "system default"}")
            DiagnosticLog.add(
                "SPEECH init failed status=$status engine=${packageName ?: "system default"}"
            )

            if (packageName != null) {
                // The named engine is not usable: drop back to the system default before giving up.
                tts?.shutdown()
                tts = null
                createEngine(null, onReady)
            } else {
                recovering = false
                if (DIAGNOSTICS_ENABLED) {
                    showDiagnostic(context.getString(R.string.speech_init_failed, status))
                }
                mainHandler.postDelayed({
                    if (generation == initGeneration && !released) recover()
                }, RETRY_DELAY_MS)
            }
            return
        }

        val defaultEngine = tts?.defaultEngine
        val engineList = tts?.engines.orEmpty()
        val engineSummary = engineList.joinToString("\n") { "${it.label} (${it.name})" }

        Log.i(TAG, "TTS init SUCCESS, engine=${packageName ?: defaultEngine}")
        Log.i(TAG, "installed engines:\n$engineSummary")

        if (DIAGNOSTICS_ENABLED) {
            showDiagnostic(context.getString(R.string.speech_engines_found, defaultEngine ?: "", engineSummary))
        }

        applyVoice()
        tts?.setSpeechRate(speechRate)
        tts?.setPitch(speechPitch)
        applyRateFromNvda()
        tts?.setOnUtteranceProgressListener(progressListener)
        ready = true
        onReady()
        flushPending()
    }

    private fun requestRecovery() {
        mainHandler.post { recover() }
    }

    private fun recover() {
        if (released || recovering) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastRecoveryAt > RECOVERY_WINDOW_MS) {
            recoveryAttempts = 0
        }
        if (recoveryAttempts >= MAX_RECOVERY_ATTEMPTS) {
            DiagnosticLog.add("SPEECH recovery skipped: too many attempts")
            return
        }

        recoveryAttempts++
        lastRecoveryAt = now
        recovering = true
        ready = false
        DiagnosticLog.add("SPEECH recovering attempt=$recoveryAttempts")

        val old = tts
        tts = null
        try {
            old?.stop()
            old?.shutdown()
        } catch (problem: Throwable) {
            Log.w(TAG, "old engine shutdown failed", problem)
        }

        createEngine(enginePackage) {
            recovering = false
            DiagnosticLog.add("SPEECH recovered")
        }

        val generation = initGeneration
        mainHandler.postDelayed({
            if (recovering && generation == initGeneration && !released) {
                DiagnosticLog.add("SPEECH init timed out")
                recovering = false
                recover()
            }
        }, INIT_TIMEOUT_MS)
    }

    private fun showDiagnostic(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(DIAG_CLIP_LABEL, text))
    }

    /**
     * Put the engine on the voice the user chose, or on the best voice for the language this
     * app runs in when nothing was chosen yet. The old code always tried Arabic first, which
     * made an English phone speak Arabic by default.
     */
    private fun applyVoice() {
        val engine = tts ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
        }

        if (voiceName.isNotEmpty()) {
            val chosen = findVoice(engine, voiceName)
            if (chosen != null) {
                val done = engine.setVoice(chosen)
                Log.i(TAG, "voice selected: ${chosen.name} locale=${chosen.locale} ok=$done")
                if (done == TextToSpeech.SUCCESS) return
            } else {
                Log.w(TAG, "stored voice not present on this engine: $voiceName")
            }
        }

        if (languageTag.isNotEmpty()) {
            val result = engine.setLanguage(Locale.forLanguageTag(languageTag))
            if (isAvailable(result)) {
                Log.i(TAG, "language selected: $languageTag")
                return
            }
        }

        for (locale in candidateLocales()) {
            val result = engine.setLanguage(locale)
            if (isAvailable(result)) {
                Log.i(TAG, "language selected: ${locale.language}")
                return
            }
        }

        Log.w(TAG, "no candidate language available on this device")
    }

    private fun candidateLocales(): List<Locale> = listOf(Locale.getDefault(), Locale.ENGLISH)

    private fun isAvailable(result: Int): Boolean =
        result == TextToSpeech.LANG_AVAILABLE ||
            result == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
            result == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE

    private fun findVoice(engine: TextToSpeech, name: String): Voice? = try {
        engine.voices?.firstOrNull { it.name == name }
    } catch (problem: Throwable) {
        null
    }

    fun speak(text: String, flush: Boolean = true, utteranceId: String = newUtteranceId()) {
        if (text.isBlank()) {
            notifyPythonDone(utteranceId)
            return
        }

        // A covered proximity sensor means the user asked for silence. The phrase is dropped, not
        // queued, because speech that came back by itself would undo the gesture.
        if (muted) {
            DiagnosticLog.add("SPEECH muted by proximity, dropped " + text.length + " chars")
            notifyPythonDone(utteranceId)
            return
        }

        val engine = tts
        if (!ready || engine == null) {
            val depth = synchronized(pendingLock) {
                if (pending.size >= MAX_PENDING_UTTERANCES) {
                    pending.removeFirst()
                }
                pending.addLast(Utterance(text, flush, utteranceId))
                pending.size
            }
            // A deferred phrase is the difference between "nothing was submitted" and "the engine
            // never came back", and only the log can tell them apart.
            DiagnosticLog.add(
                "SPEECH deferred id=" + utteranceId + " chars=" + text.length +
                    " ready=" + ready + " engine=" + (engine != null) +
                    " recovering=" + recovering + " pending=" + depth + " " + sinkState(),
            )
            Log.w(TAG, "speak() deferred: ready=$ready recovering=$recovering")
            return
        }

        val queueMode = if (flush) {
            TextToSpeech.QUEUE_FLUSH
        } else {
            TextToSpeech.QUEUE_ADD
        }

        val params = Bundle().apply {
            // Volume is per utterance on Android: the engine has no global volume.
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, speechVolume.coerceIn(0.0f, 1.0f))
        }

        val result = engine.speak(text, queueMode, params, utteranceId)
        DiagnosticLog.add(
            "SPEECH utter id=" + utteranceId + " chars=" + text.length +
                " queue=" + (if (flush) "flush" else "add") +
                " volume=" + String.format(java.util.Locale.US, "%.2f", speechVolume) +
                " result=" + result + " synth=" + synthName(engine) +
                " pending=" + synchronized(pendingLock) { pending.size } +
                " speaking=" + try {
                    engine.isSpeaking
                } catch (t: Throwable) {
                    false
                } + " " + sinkState(),
        )

        if (result == TextToSpeech.ERROR) {
            DiagnosticLog.add("SPEECH speak() returned ERROR id=$utteranceId")
            synchronized(pendingLock) {
                pending.addFirst(Utterance(text, flush, utteranceId))
            }
            requestRecovery()
            return
        }

        noteProgress(utteranceId)
        rememberText(utteranceId, text)
        Log.i(TAG, "speak() engine result=$result length=${text.length} id=$utteranceId")
    }

    private fun flushPending() {
        val items = synchronized(pendingLock) {
            val copy = pending.toList()
            pending.clear()
            copy
        }
        for (item in items) {
            speak(item.text, item.flush, item.id)
        }
    }

    private fun newUtteranceId(): String = UTTERANCE_PREFIX + System.nanoTime()

    /**
     * Ask NVDA for the rate it has saved and use it on the new engine. NVDA's synth driver pushes
     * the rate whenever it changes, but that can happen before this engine exists, so the value is
     * picked up again here.
     */
    private fun applyRateFromNvda() {
        Thread {
            try {
                val json = Python.getInstance().getModule("reader").callAttr("get_settings").toString()
                val values = JSONObject(json)
                val rate = values.optInt("rate", 50)
                val pitch = values.optInt("pitch", 50)
                val rateScale = (rate / 50.0).toFloat().coerceIn(0.5f, 3.0f)
                val pitchScale = (pitch / 50.0).toFloat().coerceIn(0.5f, 2.0f)
                mainHandler.post {
                    setRate(rateScale)
                    setPitch(pitchScale)
                }
            } catch (ignored: Throwable) {
            }
        }.start()
    }

    /** Speed for everything spoken from here on. 1.0 is the engine's normal speed. */
    fun setRate(scale: Float) {
        speechRate = scale
        tts?.setSpeechRate(scale)
    }

    /** Pitch for everything spoken from here on. 1.0 is the engine's normal pitch. */
    fun setPitch(scale: Float) {
        speechPitch = scale
        tts?.setPitch(scale)
    }

    /** Volume for everything spoken from here on, 0.0 to 1.0. Applied per utterance. */
    fun setVolume(scale: Float) {
        speechVolume = scale.coerceIn(0.0f, 1.0f)
    }

    fun speakStarted() {
        speak(context.getString(R.string.speech_started))
    }

    fun speakStopped() {
        speak(context.getString(R.string.speech_stopped))
    }

    fun stop() {
        val dropped = synchronized(pendingLock) {
            val count = pending.size
            pending.clear()
            count
        }
        val outstandingCount = synchronized(outstandingLock) {
            val count = outstanding.size
            outstanding.clear()
            count
        }
        tts?.stop()
        DiagnosticLog.add(
            "SPEECH stop, dropped pending=" + dropped + " outstanding=" + outstandingCount,
        )
    }

    /** Which engine and voice is actually in use, for the per-utterance record. */
    private fun synthName(engine: TextToSpeech): String = try {
        val voice = engine.voice
        (engine.defaultEngine ?: "?") + "/" + (voice?.name ?: "default voice")
    } catch (t: Throwable) {
        "?"
    }

    /**
     * The audio the speech will come out of: the accessibility stream the reader owns, the media
     * stream it does not, and whether anything is already playing. A reader that submits an
     * utterance into a stream at zero sounds exactly like a reader that submits nothing, and this
     * is the field that tells them apart.
     */
    private fun sinkState(): String {
        val manager = try {
            context.getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager
        } catch (t: Throwable) {
            null
        } ?: return "audio=unknown"
        return try {
            val acc = manager.getStreamVolume(android.media.AudioManager.STREAM_ACCESSIBILITY)
            val accMax = manager.getStreamMaxVolume(android.media.AudioManager.STREAM_ACCESSIBILITY)
            val music = manager.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            val musicMax = manager.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
            "audio acc=" + acc + "/" + accMax + " music=" + music + "/" + musicMax +
                " ringer=" + manager.ringerMode +
                " musicActive=" + manager.isMusicActive
        } catch (t: Throwable) {
            "audio=failed:" + t.javaClass.simpleName
        }
    }

    /**
     * Silence the reader until told otherwise. Covering the proximity sensor sets this: whatever is
     * being said stops at once and nothing new is spoken, so the gesture is not undone a moment
     * later by the next event on the screen.
     */
    fun setMuted(on: Boolean) {
        muted = on
        if (on) stop()
    }

    /**
     * Throw the engine away and build a fresh one. Used when another screen reader has had the
     * TTS engine for a while: the old binding stays dead after it lets go, so a new one is needed
     * before we can speak again.
     */
    fun reinit() {
        if (released) return

        ready = false
        recovering = true
        recoveryAttempts = 0

        // Anything still waiting will never be spoken, so NVDA must be told it is over,
        // otherwise its speech manager waits for indexes that never come back.
        val dropped = synchronized(pendingLock) {
            val copy = pending.toList()
            pending.clear()
            copy
        }
        for (item in dropped) {
            notifyPythonDone(item.id)
        }

        val old = tts
        tts = null
        try {
            old?.stop()
            old?.shutdown()
        } catch (problem: Throwable) {
            Log.w(TAG, "old engine shutdown failed", problem)
        }

        Log.i(TAG, "reinit() called")
        createEngine(enginePackage) {
            recovering = false
            Log.i(TAG, "reinit() done")
        }
    }

    fun shutdown() {
        released = true
        initGeneration++
        mainHandler.removeCallbacksAndMessages(null)
        synchronized(pendingLock) {
            pending.clear()
        }
        recovering = false

        tts?.let { engine ->
            engine.stop()
            engine.shutdown()
        }
        tts = null
        ready = false
    }

    // ---------------------------------------------------------------- engine and voice lists

    /** True once an engine answered and can speak. Python uses it to pick a sensible default. */
    fun isReady(): Boolean = ready

    /** The engine the user picked, or "" when the system default is in use. */
    fun currentEngine(): String = enginePackage ?: ""

    /** The engine actually speaking right now, which may be the system default. */
    fun resolvedEngine(): String = try {
        tts?.defaultEngine ?: enginePackage ?: ""
    } catch (problem: Throwable) {
        enginePackage ?: ""
    }

    /** The voice the user picked, or "" for the engine's own default. */
    fun currentVoice(): String = voiceName

    /**
     * Every TTS engine installed on the phone, as JSON.
     *
     * This is the list a blind user needs: it is how an Eloquence engine app, a Samsung engine
     * or a Google engine becomes visible and selectable. Nothing here is bundled; the engines
     * are the phone's own.
     */
    fun enginesJson(): String {
        val array = JSONArray()
        try {
            val default = resolvedEngine()
            val live = try {
                tts?.engines
            } catch (problem: Throwable) {
                null
            }
            if (!live.isNullOrEmpty()) {
                for (engine in live) {
                    array.put(
                        JSONObject().apply {
                            put("name", engine.name)
                            put("label", engine.label)
                            put("default", engine.name == default)
                        },
                    )
                }
                return array.toString()
            }
            // No engine instance yet: ask the package manager what is installed. This is the
            // same list TextToSpeech reports, and it is what finds an engine the user installed
            // themselves, such as Code Factory Eloquence.
            val intent = android.content.Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
            val services = context.packageManager.queryIntentServices(intent, 0)
            for (service in services) {
                val info = service.serviceInfo ?: continue
                val name = info.packageName
                if (array.toString().contains("\"" + name + "\"")) continue
                array.put(
                    JSONObject().apply {
                        put("name", name)
                        put("label", info.loadLabel(context.packageManager).toString())
                        put("default", name == default)
                    },
                )
            }
        } catch (problem: Throwable) {
            DiagnosticLog.add("SPEECH engine list failed: $problem")
        }
        return array.toString()
    }

    /**
     * Every voice of one engine, as JSON, with its language.
     *
     * A voice has to be read from an initialised engine, and initialising one is asynchronous,
     * so a short-lived instance is created and waited for. That costs up to
     * [VOICE_LIST_TIMEOUT_MS] per engine, which is why Python asks when the settings screen
     * opens rather than on every announcement. Never call this on the main thread.
     */
    fun voicesJson(engine: String): String {
        val target = if (engine.isEmpty()) resolvedEngine() else engine
        val array = JSONArray()
        try {
            val voices = voicesOf(target)
            if (voices != null) {
                for (voice in voices) {
                    array.put(
                        JSONObject().apply {
                            put("engine", target)
                            put("name", voice.name)
                            put("locale", voice.locale.toLanguageTag())
                            put("label", voice.name)
                            put("quality", voice.quality)
                            put("network", voice.isNetworkConnectionRequired)
                        },
                    )
                }
            }
        } catch (problem: Throwable) {
            DiagnosticLog.add("SPEECH voice list failed for $target: $problem")
        }
        return array.toString()
    }

    private fun voicesOf(engine: String): Set<Voice>? {
        if (engine.isEmpty()) return null
        // The live engine is already initialised: use it instead of building another one.
        if (engine == resolvedEngine()) {
            try {
                val live = tts?.voices
                if (live != null && live.isNotEmpty()) return live
            } catch (problem: Throwable) {
            }
        }

        val latch = CountDownLatch(1)
        val holder = arrayOfNulls<Set<Voice>>(1)
        var probe: TextToSpeech? = null
        try {
            val listener = TextToSpeech.OnInitListener { status ->
                if (status == TextToSpeech.SUCCESS) {
                    try {
                        holder[0] = probe?.voices
                    } catch (problem: Throwable) {
                    }
                }
                latch.countDown()
            }
            probe = TextToSpeech(context, listener, engine)
            latch.await(VOICE_LIST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (problem: Throwable) {
            DiagnosticLog.add("SPEECH voice probe failed for $engine: $problem")
        } finally {
            try {
                probe?.shutdown()
            } catch (problem: Throwable) {
            }
        }
        return holder[0]
    }

    /** Switch the engine. The new one is built immediately and the old one shut down. */
    fun setEngine(packageName: String) {
        switchEngine(packageName.ifEmpty { null })
    }

    /** Choose a voice by the name the engine reports. An empty name means "engine default". */
    fun setVoice(name: String) {
        voiceName = name
        val engine = tts
        if (engine == null || name.isEmpty()) {
            mainHandler.post { applyVoice() }
            return
        }
        val voice = findVoice(engine, name)
        if (voice == null) {
            DiagnosticLog.add("SPEECH voice not found: $name")
            return
        }
        val done = engine.setVoice(voice)
        DiagnosticLog.add("SPEECH voice set $name ok=${done == TextToSpeech.SUCCESS}")
    }

    /** Set the language the engine should speak, as a BCP 47 tag such as "en-IN". */
    fun setLanguage(tag: String) {
        languageTag = tag
        mainHandler.post {
            val engine = tts ?: return@post
            val result = engine.setLanguage(Locale.forLanguageTag(tag))
            DiagnosticLog.add("SPEECH language $tag result=$result")
        }
    }

    private fun switchEngine(packageName: String?) {
        if (packageName == enginePackage && ready) return
        ready = false
        recovering = true
        val old = tts
        tts = null
        try {
            old?.stop()
            old?.shutdown()
        } catch (problem: Throwable) {
        }
        DiagnosticLog.add("SPEECH switching engine to ${packageName ?: "system default"}")
        createEngine(packageName) {
            recovering = false
            DiagnosticLog.add("SPEECH engine ready: ${packageName ?: "system default"}")
        }
    }

    private companion object {
        const val TAG = "NVPocket"
        const val DIAGNOSTICS_ENABLED = false
        const val DIAG_CLIP_LABEL = "nvpocket-diagnostic"
        const val UTTERANCE_PREFIX = "nvpocket-"
        const val MAX_RECOVERY_ATTEMPTS = 3
        const val RECOVERY_WINDOW_MS = 30000L
        const val RETRY_DELAY_MS = 2000L
        const val INIT_TIMEOUT_MS = 6000L

        /** How long to wait before repeating a phrase the output could not carry. */
        const val OUTPUT_RETRY_MS = 250L

        /** How many unfinished utterances keep their words, for a repeat after an output failure. */
        const val MAX_REMEMBERED_UTTERANCES = 8
        const val MAX_PENDING_UTTERANCES = 8
        const val VOICE_LIST_TIMEOUT_MS = 2000L

        /** How long one utterance may go without a callback before NVDA's queue is released. */
        const val MAX_UTTERANCE_MS = 20000L
        const val WATCHDOG_TICK_MS = 2000L
    }
}
