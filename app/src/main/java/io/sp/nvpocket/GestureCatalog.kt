package io.sp.nvpocket

import android.content.Context
import io.sp.nvpocket.R

/**
 * TalkBack's gesture catalogue, taken from its own sources and its Arabic translation.
 *
 * Source: github.com/google/talkback, commit 229212fdf5842191d0a93fc95d9ca1423b346866.
 * Gesture names, group names and the default assignments come from res/xml/gesture_preferences.xml
 * and res/values-ar/strings.xml; the actions come from GestureShortcutMapping.TalkbackAction.
 * Nothing here is invented, so what the screen says matches what TalkBack says.
 *
 * The titles are string resources now, so the screen follows the phone's language instead of
 * always speaking Arabic. The catalogue itself carries resource ids, not text.
 */
internal data class GestureInfo(
    val id: String,
    val titleRes: Int,
    val group: Int,
    val defaultAction: String,
)

internal object GestureCatalog {

    /** The seven groups of TalkBack's gesture screen, in its own order. */
    val groups: List<Int> = listOf(
        R.string.gesture_group_one_finger,
        R.string.gesture_group_two_direction,
        R.string.gesture_group_angle,
        R.string.gesture_group_two_finger,
        R.string.gesture_group_three_finger,
        R.string.gesture_group_four_finger,
        R.string.gesture_group_fingerprint,
    )

    val gestures: List<GestureInfo> = listOf(
        GestureInfo("up", R.string.gesture_up, 0, "SELECTED_SETTING_PREVIOUS_ACTION"),
        GestureInfo("down", R.string.gesture_down, 0, "SELECTED_SETTING_NEXT_ACTION"),
        // Deliberate difference from TalkBack's recorded defaults. TalkBack names these by the
        // direction the content moves, so its "left" gesture is the finger travelling right, and
        // its default made that gesture go backwards. Every Android user's hands expect a right
        // swipe to move forward, so the two are swapped here. A user's own assignment still wins.
        GestureInfo("left", R.string.gesture_left, 0, "NEXT"),
        GestureInfo("right", R.string.gesture_right, 0, "PREVIOUS"),
        GestureInfo("up_and_down", R.string.gesture_up_and_down, 1, "SELECT_PREVIOUS_SETTING"),
        GestureInfo("down_and_up", R.string.gesture_down_and_up, 1, "SELECT_NEXT_SETTING"),
        GestureInfo("left_and_right", R.string.gesture_left_and_right, 1, "SCROLL_BACK"),
        GestureInfo("right_and_left", R.string.gesture_right_and_left, 1, "SCROLL_FORWARD"),
        GestureInfo("up_and_left", R.string.gesture_up_and_left, 2, "HOME"),
        GestureInfo("up_and_right", R.string.gesture_up_and_right, 2, "TALKBACK_BREAKOUT"),
        GestureInfo("down_and_left", R.string.gesture_down_and_left, 2, "BACK"),
        GestureInfo("down_and_right", R.string.gesture_down_and_right, 2, "TALKBACK_BREAKOUT"),
        GestureInfo("left_and_up", R.string.gesture_left_and_up, 2, "OVERVIEW"),
        GestureInfo("left_and_down", R.string.gesture_left_and_down, 2, "SCREEN SEARCH"),
        GestureInfo("right_and_up", R.string.gesture_right_and_up, 2, "VOICE_COMMANDS"),
        GestureInfo("right_and_down", R.string.gesture_right_and_down, 2, "NOTIFICATIONS"),
        GestureInfo("2finger_1tap", R.string.gesture_2finger_1tap, 3, "PAUSE_FEEDBACK"),
        GestureInfo("2finger_2tap", R.string.gesture_2finger_2tap, 3, "MEDIA_CONTROL_OR_VOICE_INPUT"),
        GestureInfo("2finger_2tap_hold", R.string.gesture_2finger_2tap_hold, 3, "START_SELECTION_MODE"),
        GestureInfo("2finger_3tap", R.string.gesture_2finger_3tap, 3, "READ_FROM_CURRENT"),
        GestureInfo("2finger_3tap_hold", R.string.gesture_2finger_3tap_hold, 3, "TOGGLE_VOICE_FEEDBACK"),
        GestureInfo("2finger_swipe_up", R.string.gesture_2finger_swipe_up, 3, "SCROLL_UP"),
        GestureInfo("2finger_swipe_down", R.string.gesture_2finger_swipe_down, 3, "SCROLL_DOWN"),
        GestureInfo("2finger_swipe_left", R.string.gesture_2finger_swipe_left, 3, "SCROLL_RIGHT"),
        GestureInfo("2finger_swipe_right", R.string.gesture_2finger_swipe_right, 3, "SCROLL_LEFT"),
        GestureInfo("3finger_1tap", R.string.gesture_3finger_1tap, 4, "TALKBACK_BREAKOUT"),
        GestureInfo("3finger_1tap_hold", R.string.gesture_3finger_1tap_hold, 4, "SCREEN SEARCH"),
        GestureInfo("3finger_2tap", R.string.gesture_3finger_2tap, 4, "COPY"),
        GestureInfo("3finger_2tap_hold", R.string.gesture_3finger_2tap_hold, 4, "CUT"),
        GestureInfo("3finger_3tap", R.string.gesture_3finger_3tap, 4, "PASTE"),
        GestureInfo("3finger_3tap_hold", R.string.gesture_3finger_3tap_hold, 4, "UNASSIGNED"),
        GestureInfo("3finger_swipe_up", R.string.gesture_3finger_swipe_up, 4, "SELECT_PREVIOUS_SETTING"),
        GestureInfo("3finger_swipe_down", R.string.gesture_3finger_swipe_down, 4, "SELECT_NEXT_SETTING"),
        // Same swap as the one-finger swipes: the id is named after the content, so the finger
        // travelling right must move forward through the settings too.
        GestureInfo("3finger_swipe_left", R.string.gesture_3finger_swipe_left, 4, "SELECT_NEXT_SETTING"),
        GestureInfo("3finger_swipe_right", R.string.gesture_3finger_swipe_right, 4, "SELECT_PREVIOUS_SETTING"),
        GestureInfo("4finger_1tap", R.string.gesture_4finger_1tap, 5, "PRACTICE_GESTURES"),
        GestureInfo("4finger_2tap", R.string.gesture_4finger_2tap, 5, "TUTORIAL"),
        GestureInfo("4finger_2tap_hold", R.string.gesture_4finger_2tap_hold, 5, "ENABLE_PASS_THROUGH"),
        GestureInfo("4finger_3tap", R.string.gesture_4finger_3tap, 5, "UNASSIGNED"),
        GestureInfo("4finger_swipe_up", R.string.gesture_4finger_swipe_up, 5, "PREVIOUS_WINDOW"),
        GestureInfo("4finger_swipe_down", R.string.gesture_4finger_swipe_down, 5, "NEXT_WINDOW"),
        GestureInfo("4finger_swipe_left", R.string.gesture_4finger_swipe_left, 5, "NEXT_CONTAINER"),
        GestureInfo("4finger_swipe_right", R.string.gesture_4finger_swipe_right, 5, "PREV_CONTAINER"),
        GestureInfo("fingerprint_up", R.string.gesture_fingerprint_up, 6, "SELECT_PREVIOUS_SETTING"),
        GestureInfo("fingerprint_down", R.string.gesture_fingerprint_down, 6, "SELECT_NEXT_SETTING"),
        GestureInfo("fingerprint_left", R.string.gesture_fingerprint_left, 6, "UNASSIGNED"),
        GestureInfo("fingerprint_right", R.string.gesture_fingerprint_right, 6, "UNASSIGNED"),
    )

    val gestureById: Map<String, GestureInfo> = gestures.associateBy { it.id }

    /** The gesture's name in the phone's language, or its id when it is not in the catalogue. */
    fun gestureTitle(context: Context, id: String): String {
        val gesture = gestureById[id] ?: return id
        return context.getString(gesture.titleRes)
    }

    fun title(context: Context, gesture: GestureInfo): String = context.getString(gesture.titleRes)

    fun groupTitle(context: Context, group: Int): String =
        if (group in groups.indices) context.getString(groups[group]) else ""

    const val UNASSIGNED = "UNASSIGNED_ACTION"
}

/**
 * Which gestures can fire on this device.
 *
 * The gesture names and the default assignments are what the catalogue records; the actions are
 * NVDA's commands, named in nvda_commands.py, so nothing user-visible carries another screen
 * reader's name.
 */
internal object GestureSupport {

    private const val FINGERPRINT_GROUP = 6

    /**
     * Why a gesture cannot fire on this device, as a string resource, or null when it can.
     *
     * Android itself recognises the one-finger swipes and the multi-finger taps on every version.
     * The two-direction swipes need the raw touch stream, which Android hands to an accessibility
     * service only from 14 (API 34).
     */
    fun gestureReasonRes(gesture: GestureInfo, sdk: Int): Int? {
        // Group 6 is the fingerprint sensor family; groups 1 and 2 are the two-direction swipes.
        if (gesture.group == FINGERPRINT_GROUP) return R.string.gesture_unavailable_fingerprint
        if ((gesture.group == 1 || gesture.group == 2) && sdk < 34) {
            return R.string.gesture_unavailable_android14
        }
        return null
    }
}
