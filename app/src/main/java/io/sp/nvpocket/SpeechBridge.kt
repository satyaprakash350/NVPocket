package io.sp.nvpocket

/**
 * The Android speech engine, as Python sees it.
 *
 * NVDA's Android speech driver lives on the Python side; this object is the only way it reaches
 * the phone's own text to speech engines. Everything here is called from Python, which is why
 * the functions are static.
 */
object SpeechBridge {

    private var controller: SpeechController? = null

    @JvmStatic
    fun attach(value: SpeechController) {
        controller = value
    }

    @JvmStatic
    fun detach() {
        controller = null
    }

    @JvmStatic
    fun speak(text: String) {
        controller?.speak(text, false)
    }

    @JvmStatic
    fun speak(text: String, utteranceId: String) {
        controller?.speak(text, false, utteranceId)
    }

    @JvmStatic
    fun setRate(scale: Float) {
        controller?.setRate(scale)
    }

    @JvmStatic
    fun setPitch(scale: Float) {
        controller?.setPitch(scale)
    }

    @JvmStatic
    fun setVolume(scale: Float) {
        controller?.setVolume(scale)
    }

    @JvmStatic
    fun stop() {
        controller?.stop()
    }

    @JvmStatic
    fun isAttached(): Boolean = controller != null

    /**
     * One block of text about the speech engine, for the diagnostic report.
     *
     * It names every engine the phone reports and which one is in use. Without it, "it speaks but
     * not with the engine I chose" is invisible: the choice lives in a settings screen and leaves
     * no trace anywhere a report can see.
     */
    @JvmStatic
    fun describe(): String {
        val speech = controller ?: return "controller: not attached"
        val builder = StringBuilder()
        builder.append("ready: ").append(speech.isReady()).append('\n')
        builder.append("engine chosen: ")
            .append(speech.currentEngine().ifEmpty { "(phone default)" })
            .append('\n')
        builder.append("engine speaking: ")
            .append(speech.resolvedEngine().ifEmpty { "(unknown)" })
            .append('\n')
        builder.append("voice: ")
            .append(speech.currentVoice().ifEmpty { "(engine default)" })
            .append('\n')
        builder.append("engines:\n").append(speech.enginesJson()).append('\n')
        return builder.toString()
    }

    /** True when an engine answered and can speak right now. */
    @JvmStatic
    fun isReady(): Boolean = controller?.isReady() ?: false

    /** Every installed engine, as JSON: name, label and whether it is the phone's default. */
    @JvmStatic
    fun engines(): String = controller?.enginesJson() ?: "[]"

    /** Every voice of one engine, as JSON. Blocks briefly, so call it off the main thread. */
    @JvmStatic
    fun voices(engine: String): String = controller?.voicesJson(engine) ?: "[]"

    @JvmStatic
    fun currentEngine(): String = controller?.currentEngine() ?: ""

    @JvmStatic
    fun resolvedEngine(): String = controller?.resolvedEngine() ?: ""

    @JvmStatic
    fun currentVoice(): String = controller?.currentVoice() ?: ""

    @JvmStatic
    fun setEngine(packageName: String) {
        controller?.setEngine(packageName)
    }

    @JvmStatic
    fun setVoice(name: String) {
        controller?.setVoice(name)
    }

    @JvmStatic
    fun setLanguage(tag: String) {
        controller?.setLanguage(tag)
    }
}
