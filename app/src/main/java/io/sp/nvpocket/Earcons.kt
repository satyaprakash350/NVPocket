package io.sp.nvpocket

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.util.Log

/**
 * Navigation sounds: one short tone for the role of the element a finger or a swipe lands on.
 *
 * Fourteen of the tones are files from the default pack of the Navigation Sounds NVDA add-on, at
 * the commit recorded in LICENCES/NOTICE.txt; which file each role uses follows that add-on's own
 * convention, as the user asked. The remaining two, entering and leaving a list, are generated for
 * this port by tools/make-earcons.py. Nothing comes from that add-on's TalkBack, voiceover or
 * jieshuo packs. None of the tones is longer than 100 ms, so a tone never delays the speech that
 * follows it.
 *
 * A SoundPool is used rather than the MediaPlayer the boot earcons use: a MediaPlayer costs a
 * file open and a decoder setup per sound, which is right twice a boot and wrong on every
 * swipe. The pool is loaded once when the service starts and plays on the accessibility audio
 * usage, which is its own stream, so a tone never interrupts speech and speech never
 * interrupts a tone.
 */
object Earcons {

    private const val TAG = "NVPocket"
    private const val MAX_STREAMS = 4

    /** A tone at full speech volume is a little below clipping, so two never add up to noise. */
    private const val MAX_GAIN = 0.9f

    private var pool: SoundPool? = null
    private val soundIds = HashMap<Int, Int>()
    private var enabled = true
    private var volume = MAX_GAIN

    private val all = intArrayOf(
        R.raw.earcon_button,
        R.raw.earcon_link,
        R.raw.earcon_heading,
        R.raw.earcon_edit,
        R.raw.earcon_tab,
        R.raw.earcon_slider,
        R.raw.earcon_progress,
        R.raw.earcon_image,
        R.raw.earcon_checkbox,
        R.raw.earcon_radio,
        R.raw.earcon_switch,
        R.raw.earcon_tick,
        R.raw.earcon_first,
        R.raw.earcon_last,
        R.raw.earcon_list_enter,
        R.raw.earcon_list_leave,
    )

    /** The tone for a role token, and the quiet tick for anything without one of its own. */
    fun resForRole(role: String?): Int = when (role) {
        "button" -> R.raw.earcon_button
        "link" -> R.raw.earcon_link
        "heading" -> R.raw.earcon_heading
        "edit" -> R.raw.earcon_edit
        "tab" -> R.raw.earcon_tab
        "slider" -> R.raw.earcon_slider
        "progress" -> R.raw.earcon_progress
        "image" -> R.raw.earcon_image
        "checkbox" -> R.raw.earcon_checkbox
        "radio" -> R.raw.earcon_radio
        "switch" -> R.raw.earcon_switch
        else -> R.raw.earcon_tick
    }

    /** Load the pool once. Safe to call more than once; later calls do nothing. */
    fun attach(context: Context) {
        if (pool != null) return
        enabled = SoundPrefs.enabled(context)
        try {
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val created = SoundPool.Builder()
                .setMaxStreams(MAX_STREAMS)
                .setAudioAttributes(attributes)
                .build()
            pool = created
            for (resId in all) {
                try {
                    soundIds[resId] = created.load(context, resId, 1)
                } catch (problem: Throwable) {
                    Log.w(TAG, "earcon load failed: " + resId, problem)
                }
            }
            DiagnosticLog.add("earcons: " + all.size + " tones loaded, enabled=" + enabled)
        } catch (problem: Throwable) {
            Log.w(TAG, "earcons unavailable", problem)
            DiagnosticLog.add("earcons: load failed: " + problem)
            pool = null
        }
    }

    fun setEnabled(on: Boolean) {
        enabled = on
    }

    /** Follow the speech volume the user set, so there is one volume to think about, not two. */
    fun setVolumePercent(percent: Int) {
        volume = (percent.coerceIn(0, 100) / 100f) * MAX_GAIN
    }

    /** True when navigation sounds are on, so a log line can say a tone was skipped on purpose. */
    fun isEnabled(): Boolean = enabled

    /** Play one tone and say whether it really reached the pool. */
    fun play(resId: Int): Boolean {
        if (!enabled) return false
        val current = pool ?: return false
        val soundId = soundIds[resId] ?: return false
        return try {
            current.play(soundId, volume, volume, 1, 0, 1.0f) > 0
        } catch (problem: Throwable) {
            Log.w(TAG, "earcon play failed", problem)
            false
        }
    }

    /**
     * The tone's name, so the log can say which sound came with a stop. A blind user cannot name a
     * tone he has just heard, so the log has to name it for him.
     */
    fun nameOf(resId: Int): String = when (resId) {
        R.raw.earcon_button -> "button"
        R.raw.earcon_link -> "link"
        R.raw.earcon_heading -> "heading"
        R.raw.earcon_edit -> "edit"
        R.raw.earcon_tab -> "tab"
        R.raw.earcon_slider -> "slider"
        R.raw.earcon_progress -> "progress"
        R.raw.earcon_image -> "image"
        R.raw.earcon_checkbox -> "checkbox"
        R.raw.earcon_radio -> "radio"
        R.raw.earcon_switch -> "switch"
        R.raw.earcon_tick -> "tick"
        R.raw.earcon_first -> "first"
        R.raw.earcon_last -> "last"
        R.raw.earcon_list_enter -> "list-enter"
        R.raw.earcon_list_leave -> "list-leave"
        else -> "unknown"
    }

    /**
     * Read the speech volume from the reader, which is where the number lives. Called when the
     * service starts and after the settings window applies, so a volume change is heard at once.
     */
    fun refreshFromReader() {
        try {
            val json = com.chaquo.python.Python.getInstance()
                .getModule("reader")
                .callAttr("get_settings")
                .toString()
            setVolumePercent(org.json.JSONObject(json).optInt("volume", 100))
        } catch (problem: Throwable) {
            Log.w(TAG, "earcon volume read failed", problem)
        }
    }
}

/**
 * Whether navigation sounds are on. The port's own setting, not NVDA's: NVDA has no such
 * option, so it lives beside the app's other preferences rather than in NVDA's configuration.
 */
object SoundPrefs {

    private const val FILE = "nvpocket_sounds"
    private const val KEY_ENABLED = "navigation_sounds"

    /** TalkBack users expect earcons, and a reader that is silent between words feels dead. */
    fun enabled(context: Context): Boolean = context
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)
        .getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, on)
            .apply()
        Earcons.setEnabled(on)
    }
}
