package io.sp.nvpocket

import android.content.Context

/**
 * The Android behaviours this port adds, which NVDA itself has no setting for.
 *
 * Each one is stored on its own from the start, defaulting to on, so that the NVDA settings tree
 * can grow an Android category later without any of these behaviours changing under the user's
 * fingers. Until that category exists there is no visible switch; the value is read here, once,
 * and every caller asks this object rather than reading a preference name of its own.
 */
object AndroidPrefs {

    private const val FILE = "nvpocket_android"

    /** The volume keys move the reader's own stream while a finger is on the screen. */
    const val KEY_VOLUME_KEYS = "volume_keys_with_finger"

    /**
     * Covering the proximity sensor silences the reader.
     *
     * Off, and the user asked for it to be off after testing it: the sensor on his phone read
     * "covered" whenever a finger touched the screen below the earpiece, which silenced the reader
     * in ordinary use. The behaviour is kept here, dormant, and nothing on the default path reads
     * the sensor.
     */
    const val KEY_PROXIMITY = "proximity_silence"

    fun volumeKeysWithFinger(context: Context): Boolean = prefs(context).getBoolean(KEY_VOLUME_KEYS, true)

    fun setVolumeKeysWithFinger(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_VOLUME_KEYS, on).apply()
    }

    fun proximitySilence(context: Context): Boolean = prefs(context).getBoolean(KEY_PROXIMITY, false)

    fun setProximitySilence(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_PROXIMITY, on).apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
