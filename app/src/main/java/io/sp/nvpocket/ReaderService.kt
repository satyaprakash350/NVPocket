package io.sp.nvpocket

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.accessibilityservice.AccessibilityServiceInfo
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.MediaPlayer
import android.os.BatteryManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.chaquo.python.Python
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Android half of the reader. The Kotlin in this file was written for this port: the
 * touch-exploration model, the event queue, typing echo and swipe navigation are the port's own
 * Android layer, as LICENCES/NOTICE.txt says. NVDA itself stays responsible for turning text into
 * speech.
 */
class ReaderService : AccessibilityService() {

    private var speech: SpeechController? = null
    private var eventQueue: EventQueue? = null

    private val typingTracker = TypingTracker()

    private var navThread: HandlerThread? = null
    private var navHandler: Handler? = null

    private var gestures: GestureEngine? = null
    private var ring: SettingsRing? = null

    @Volatile
    private var voiceFeedback = true

    /**
     * True while a swipe this service sent is in flight.
     *
     * A swipe we inject comes back through the touch pipeline, and with touch exploration on it
     * can reach onGesture as a one-finger swipe, which would move the focus instead of letting
     * the app scroll. Gestures are ignored for as long as this is set.
     */
    @Volatile
    private var injectingSwipe = false

    /** Set once Python has finished booting, so the slow-boot message stops being relevant. */
    @Volatile
    private var readerBooted = false

    /** True when the slow-boot message was actually spoken, so it can be cut off when ready. */
    @Volatile
    private var startingSpoken = false

    /** The NVDA start earcon, held so real speech can cut it off. */
    private var startSound: MediaPlayer? = null

    /** The NVDA exit earcon, held so it is not released before it has been heard. */
    private var exitSound: MediaPlayer? = null

    /** Set once the exit earcon has been decided, so unbind and destroy do not both play it. */
    private var exitCueDone = false
    private var sayAllThread: Thread? = null

    // Navigation sounds: the role of the last stop, whether it was in a list, and when the last
    // tone played. Together they make a tone mean something rather than just make noise: the same
    // role twice is a tick, not the role tone again.
    private var lastStopRole: String? = null
    private var lastStopInList: Boolean? = null
    private var lastStopSoundAt = 0L
    /** When the last stop was written to the log, so one landing is one line, not two. */
    private var lastStopLoggedAt = 0L

    /** True while at least one finger is on the screen: the user is talking to the reader. */
    @Volatile
    private var fingerDown = false

    /** True while the proximity sensor is covered, which means the reader keeps quiet. */
    @Volatile
    private var proximityCovered = false

    private var proximityManager: SensorManager? = null
    private var proximityListener: SensorEventListener? = null
    private var lastSelectionText = ""
    private var lastTypedChar = '\u0000'
    private var lastTypedAt = 0L

    @Volatile
    private var lastSpoken: String = ""

    @Volatile
    private var lastText: String? = null

    @Volatile
    private var lastAt = 0L

    private val eventCounts = HashMap<String, Int>()

    // Spoken messages, read from resources so they follow the phone's language.
    private val noElement: String get() = getString(R.string.reader_no_element)
    private val noScroll: String get() = getString(R.string.reader_no_scroll)
    private val unavailable: String get() = getString(R.string.reader_gesture_unavailable)
    private val voiceOn: String get() = getString(R.string.reader_voice_on)
    private val voiceOff: String get() = getString(R.string.reader_voice_off)
    private val paused: String get() = getString(R.string.reader_paused)
    private val resumed: String get() = getString(R.string.reader_resumed)
    private val volumeLabel: String get() = getString(R.string.reader_volume)
    private val timeLabel: String get() = getString(R.string.reader_time_date)
    private val batteryLabel: String get() = getString(R.string.reader_battery)
    private val separator: String get() = getString(R.string.reader_separator)

    override fun onServiceConnected() {
        super.onServiceConnected()
        val bootClock = SystemClock.elapsedRealtime()

        // The user has just switched the reader on and cannot see whether anything happened.
        // NVDA's own start earcon says "starting" within milliseconds, long before Python exists.
        // It is a sound and not speech on purpose: speech would need the engine still starting up.
        playStartSound()

        fun mark(stage: String) {
            DiagnosticLog.add("boot +" + (SystemClock.elapsedRealtime() - bootClock) + "ms: " + stage)
        }

        // First thing: this run's log file. It is one file, overwritten at each start, so there is
        // never a choice to make about which log to send.
        DiagnosticLog.attach(this)
        mark("service connected")

        val controller = SpeechController(this)
        speech = controller
        SpeechBridge.attach(controller)
        // attach() is what creates the speech engine. The callback is empty on purpose: the reader
        // must not announce that it started, but it still has to start the engine.
        controller.attach { }
        mark("speech controller attached")

        // A boot that takes longer than this is one the user will notice. Say "starting" once,
        // rather than leaving a tone and silence; the message is cut off as soon as the reader
        // can speak for itself.
        navHandler?.postDelayed({
            if (!readerBooted) {
                startingSpoken = true
                stopStartSound()
                speech?.speak(getString(R.string.speech_starting))
            }
        }, SLOW_BOOT_MS)

        mark("python start called")
        try {
            Python.getInstance().getModule("reader").callAttr("start")
        } catch (t: Throwable) {
            Log.e(TAG, "python start failed", t)
            DiagnosticLog.add("boot: python start failed: " + t)
        }
        readerBooted = true
        mark("python start returned")
        // The tones load with the service and follow the speech volume, which only Python knows:
        // NVDA's configuration is the one place that number lives.
        Earcons.attach(this)
        refreshEarconVolume()
        startProximityWatch()
        if (startingSpoken) {
            startingSpoken = false
            // Do not let a leftover "starting" talk over the first real announcement.
            speech?.stop()
        }

        eventQueue?.shutdown()
        eventQueue = EventQueue(consumer = ::handleEvent)

        startNavigationThread()
        requestInteractiveWindows()
        logEnabledServices()

        ring = SettingsRing(this) { text -> speak(text) }
        ReaderBridge.attach(this)
        gestures = GestureEngine(this) { commandId -> runNvdaCommand(commandId) }
        mark("reader ready")
    }

    /**
     * NVDA's own start earcon, the moment the reader is switched on.
     *
     * A blind user who has just enabled the service hears nothing for a second or two while Python
     * starts, which is indistinguishable from a reader that failed to start. The sound is decoded
     * by the audio hardware, so it plays before any engine or interpreter exists.
     */
    private fun playStartSound() {
        val now = SystemClock.elapsedRealtime()
        val sinceLast = now - lastStartSoundAt
        // The system also rebinds this service on its own, for instance after a crash. That is not
        // the user switching the reader on, so a start this close to the previous one stays quiet.
        if (sinceLast < SOUND_DEBOUNCE_MS) {
            DiagnosticLog.add("start sound skipped: service restarted " + sinceLast + "ms after the last start")
            return
        }
        lastStartSoundAt = now
        startSound = playEarcon(R.raw.nvda_start, "start")
        DiagnosticLog.add("start sound played, ringer " + ringerModeName())
    }

    /**
     * NVDA's exit earcon. Only a real stop earns it: the service is also destroyed when the system
     * recycles it, and that restart must stay silent.
     */
    private fun playExitSound(reason: String) {
        if (exitCueDone) return
        exitCueDone = true
        stopStartSound()
        exitSound = playEarcon(R.raw.nvda_exit, "exit")
        DiagnosticLog.add("exit sound played (" + reason + "), ringer " + ringerModeName())
    }

    /**
     * One NVDA earcon, on the same audio usage as the reader's speech so it follows the reader's
     * own volume rather than the ringtone. Silent and vibrate mode usually mean the sound is not
     * wanted or not heard, so there the same cue is also given as a short vibration.
     */
    private fun playEarcon(resId: Int, name: String): MediaPlayer? {
        var player: MediaPlayer? = null
        try {
            player = MediaPlayer.create(this, resId)
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            player.setOnCompletionListener { done ->
                try {
                    done.release()
                } catch (t: Throwable) {
                }
                if (startSound === done) startSound = null
                if (exitSound === done) exitSound = null
            }
            player.start()
        } catch (t: Throwable) {
            Log.w(TAG, name + " sound failed", t)
            DiagnosticLog.add(name + " sound failed: " + t)
            try {
                player?.release()
            } catch (x: Throwable) {
            }
            player = null
        }
        if (ringerMode() != AudioManager.RINGER_MODE_NORMAL) vibrateCue()
        return player
    }

    /** The start earcon must never talk over the first thing the reader says. */
    private fun stopStartSound() {
        val player = startSound ?: return
        startSound = null
        try {
            if (player.isPlaying) player.stop()
            player.release()
        } catch (t: Throwable) {
        }
    }

    private fun ringerMode(): Int = try {
        (getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.ringerMode
            ?: AudioManager.RINGER_MODE_NORMAL
    } catch (t: Throwable) {
        AudioManager.RINGER_MODE_NORMAL
    }

    private fun ringerModeName(): String = when (ringerMode()) {
        AudioManager.RINGER_MODE_SILENT -> "silent"
        AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
        else -> "normal"
    }

    /** A tactile version of the cue, for a phone that is on silent or vibrate. */
    private fun vibrateCue() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator == null || !vibrator.hasVibrator()) return
            vibrator.vibrate(VibrationEffect.createOneShot(CUE_VIBRATE_MS, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (t: Throwable) {
            Log.w(TAG, "cue vibration failed", t)
        }
    }

    /**
     * True while the user still has this reader switched on. The setting is written before the
     * service is unbound, so it already tells the truth by the time unbind and destroy run.
     */
    private fun isReaderEnabled(): Boolean = try {
        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )
        if (enabled == null) {
            true
        } else {
            val full = packageName + "/" + ReaderService::class.java.name
            val short = packageName + "/." + ReaderService::class.java.simpleName
            enabled.split(':').any { it.equals(full, true) || it.equals(short, true) }
        }
    } catch (t: Throwable) {
        Log.w(TAG, "could not read the enabled services", t)
        true
    }

    private fun startNavigationThread() {
        val thread = HandlerThread(NAV_THREAD_NAME)
        thread.start()
        navThread = thread
        navHandler = Handler(thread.looper)
    }

    private fun stopNavigationThread() {
        navHandler?.removeCallbacksAndMessages(null)
        navThread?.quitSafely()
        navThread = null
        navHandler = null
    }

    /** The windows the user can see, so swipe navigation can walk across them. */
    private fun requestInteractiveWindows() {
        val info = serviceInfo ?: return
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        serviceInfo = info
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return

        val type = e.eventType
        val name = eventName(type)
        val count = (eventCounts[name] ?: 0) + 1
        eventCounts[name] = count

        if (type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            announceTyping(e)
            return
        }

        // A finger down means the user is talking to the reader, not to the media app, so the
        // volume keys are taken over for as long as it lasts. These two events are tracked here
        // rather than through the queue: they are state, not something to announce.
        if (type == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START) {
            fingerDown = true
            return
        }
        if (type == AccessibilityEvent.TYPE_TOUCH_INTERACTION_END) {
            fingerDown = false
            return
        }

        if (type !in HANDLED_TYPES) {
            // Every event type is counted, so a report shows what the service really receives.
            if (count <= 3) {
                Log.i(TAG, "other event " + name)
            }
            return
        }

        eventQueue?.offer(e)
    }

    private fun handleEvent(event: AccessibilityEvent) {
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_HOVER_ENTER -> onHover(event)
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED -> onFocusLanded(event)
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> onWindow(event)
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> onSelectionChanged(event)
        }
    }

    /**
     * A finger landed on something. Find the element that can actually be focused, put focus on
     * it and stay quiet: the focus event speaks. If the element is focused already, or focus was
     * refused, speak here, once.
     */
    private fun onHover(event: AccessibilityEvent) {
        val source = sourceOf(event) ?: return

        if (isStatusBarItem(source)) {
            Log.i(TAG, "event hoverEnter [" + classNameOf(source) + "] -> status bar, silent")
            return
        }

        val target = findFocusTarget(source)

        if (target == null) {
            Log.i(TAG, "event hoverEnter [" + classNameOf(source) + "] -> none")
            return
        }

        val label = describeNode(target)

        if (target.isAccessibilityFocused) {
            Log.i(TAG, "event hoverEnter [" + classNameOf(target) + "] -> " + label + " (already focused)")
            val earcon = playStopSound(target)
            logStop(target, label, earcon)
            speak(label)
            return
        }

        val focused = try {
            target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        } catch (t: Throwable) {
            Log.w(TAG, "accessibility focus failed", t)
            false
        }

        Log.i(TAG, "event hoverEnter [" + classNameOf(target) + "] -> " + label + " focus=" + focused)

        if (!focused) {
            playStopSound(target)
            speak(label)
        }
    }

    private fun onFocusLanded(event: AccessibilityEvent) {
        val node = sourceOf(event) ?: return

        if (isStatusBarItem(node)) {
            Log.i(TAG, "event accessibilityFocused [" + classNameOf(node) + "] -> status bar, silent")
            return
        }

        val label = describeNode(node)
        Log.i(TAG, "event accessibilityFocused [" + classNameOf(node) + "] -> " + label)
        val earcon = playStopSound(node)
        // A focus we placed ourselves a moment ago has already been written by the swipe that
        // placed it; writing it twice would make one landing look like two stops.
        if (SystemClock.elapsedRealtime() - lastStopLoggedAt >= SOUND_REPEAT_MS) {
            logStop(node, label, earcon)
        }
        speak(label)
    }

    private fun onWindow(event: AccessibilityEvent) {
        // A screen that has just opened should start at its first element. Android's own idea of
        // first is often the navigation bar at the bottom, which is the least useful thing on the
        // screen and leaves the user walking backwards to reach the content.
        focusFirstInNewWindow(event)

        val node = sourceOf(event)
        val title = firstNonBlank(
            node?.paneTitle?.toString(),
            node?.contentDescription?.toString(),
            event.text?.joinToString(" ")?.trim()
        )

        val dialog = node != null && looksLikeDialog(node, 0)
        val body = if (dialog) dialogBody(node, title) else null

        val text = firstNonBlank(body, title) ?: return
        Log.i(TAG, "event windowStateChanged [" + (node?.let { classNameOf(it) } ?: "none") + "] -> " + text)
        speak(text)
    }

    /** Windows whose first element has already been taken care of. */
    private val focusedWindows = HashSet<Int>()

    /**
     * Put accessibility focus on the first real element of a window that has just opened.
     *
     * Deliberately narrow: only a window never seen before, only after the content has had a
     * moment to lay out, only when nothing in that window already holds accessibility focus, and
     * never the system's own bars. That keeps it away from the focus restoration after an install,
     * a removal or a toggle, which sets its own target on purpose.
     */
    private fun focusFirstInNewWindow(event: AccessibilityEvent) {
        val windowId = event.windowId
        if (windowId < 0) return
        synchronized(focusedWindows) {
            if (focusedWindows.size > MAX_TRACKED_WINDOWS) focusedWindows.clear()
            if (!focusedWindows.add(windowId)) return
        }
        navHandler?.postDelayed({
            try {
                focusFirstElement(windowId)
            } catch (t: Throwable) {
                Log.w(TAG, "focus on the new window failed", t)
            }
        }, FOCUS_NEW_WINDOW_MS)
    }

    private fun focusFirstElement(windowId: Int) {
        val window = safeWindows().firstOrNull { it.id == windowId } ?: return
        val root = window.root ?: return
        val package_ = try {
            root.packageName?.toString().orEmpty()
        } catch (t: Throwable) {
            ""
        }
        if (package_ == "com.android.systemui") return
        // Something already has accessibility focus here: the screen placed it itself.
        val existing = try {
            root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
        } catch (t: Throwable) {
            null
        }
        if (existing != null) return
        val first = firstElementIn(root, 0) ?: return
        val moved = try {
            first.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        } catch (t: Throwable) {
            false
        }
        val chosenLabel = try {
            ownLabel(first) ?: "-"
        } catch (t: Throwable) {
            "-"
        }
        val clickable = try {
            first.isClickable
        } catch (t: Throwable) {
            false
        }
        val children = try {
            first.childCount
        } catch (t: Throwable) {
            -1
        }
        if (moved) {
            DiagnosticLog.add(
                "focus: first element of window " + windowId + " is " + describeNodeForLog(first) +
                    " label=" + chosenLabel + " len=" + chosenLabel.length +
                    " clickable=" + clickable + " children=" + children,
            )
        } else {
            DiagnosticLog.add("focus: could not focus the first element of window " + windowId)
        }
    }

    /**
     * The first element a user would want to hear: the first visible node, reading order, that
     * carries a label or can be acted on. Plain containers are stepped over, which is what stops
     * the answer being the root of the screen.
     */
    private fun firstElementIn(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > MAX_FOCUS_SEARCH_DEPTH) return null
        var wrapper: AccessibilityNodeInfo? = null
        for (index in 0 until node.childCount) {
            val child = try {
                node.getChild(index)
            } catch (t: Throwable) {
                null
            } ?: continue
            val visible = try {
                child.isVisibleToUser
            } catch (t: Throwable) {
                false
            }
            if (!visible) continue
            val label = firstNonBlank(
                child.text?.toString(),
                child.contentDescription?.toString(),
                child.paneTitle?.toString(),
            )
            // A container is not an element. Almost every view reports itself focusable, and
            // almost every view has a non-empty action list (ACCESSIBILITY_FOCUS alone is
            // enough), so the old test matched the window's own root layout on every screen and
            // the reader announced the whole page as one blob. A real element carries words or
            // can actually be acted on.
            val actionable = try {
                isActionable(child)
            } catch (t: Throwable) {
                false
            }
            if (label == null && child.childCount >= MAX_CONTAINER_LOG_CHILDREN) {
                DiagnosticLog.add("focus: stepped over container " + describeNodeForLog(child))
            }
            val deeper = firstElementIn(child, depth + 1)
            if (label != null) {
                // Words of its own make it the element even when it has children: a settings row
                // that says "Shortcut" and owns a switch is the row, not the switch.
                return child
            }
            if (actionable) {
                // An actionable wrapper with no words of its own is only the answer when nothing
                // inside it qualifies.
                if (deeper == null) return child
                if (wrapper == null) wrapper = child
            }
            if (deeper != null) return deeper
        }
        return wrapper
    }

    /**
     * Every gesture goes through the assignment the user made, the way TalkBack does it. The
     * defaults follow TalkBack except for the horizontal ones: a swipe right moves forward and a
     * swipe left moves back, which is what hands expect on Android. The two-finger horizontal
     * swipes stay as they are, because there the finger moves the content and left is forward.
     */
    override fun onGesture(gestureId: Int): Boolean {
        if (injectingSwipe) {
            // Our own swipe, on its way to the app. It is not the user asking for a command.
            Log.i(TAG, "gesture id=" + gestureId + " ignored: a swipe we sent is in flight")
            return false
        }
        if (letSystemScroll(gestureId)) return false
        Log.i(TAG, "gesture id=" + gestureId)
        val handled = gestures?.onSystemGesture(gestureId) ?: false
        if (!handled) {
            Log.i(TAG, "gesture id=" + gestureId + " has no action")
        }
        return handled
    }


    /**
     * True when a vertical two-finger swipe should go to Android instead of to a command.
     *
     * With nothing scrollable under the finger there is no scroll to perform, and Android's own
     * two-finger swipe down is how the notification shade opens. The port used to consume the
     * gesture anyway and answer "nothing to scroll", which left that gesture dead. This decides
     * in the callback, because the callback is the only place that can still hand the gesture
     * back to the system.
     *
     * Horizontal two-finger swipes are never handed back: nothing in Android uses them, and they
     * are how a home screen turns its page.
     */
    private fun letSystemScroll(gestureId: Int): Boolean {
        val name = GestureEngine.gestureNameForSystemId(gestureId) ?: return false
        if (name != "2finger_swipe_up" && name != "2finger_swipe_down") return false
        val command = GesturePrefs.commandFor(this, name)
        if (command != "SCROLL_UP" && command != "SCROLL_DOWN") return false
        // A candidate that exists is not a candidate that will act. A launcher keeps a scroll
        // view that refuses every scroll action it is offered, and injecting a swipe there is
        // cancelled by the system before the launcher's own gesture handler sees anything, so its
        // app list never opens. What decides the hand-back is whether any candidate declares a
        // scroll action at all: if none does, the gesture goes to Android and the launcher does
        // its own thing.
        val willAct = try {
            (scrollContainers() + windowRoots()).any { declaresScrollAction(it) }
        } catch (t: Throwable) {
            // Unsure is not a reason to take the gesture away from the user.
            true
        }
        if (willAct) return false
        DiagnosticLog.add("two-finger vertical swipe handed to the system: no node declares a scroll action")
        return true
    }

    /**
     * Raw touches, used for the two-direction swipes. Android only delivers these from 14 (API 34);
     * on older versions the gestures Android itself recognises still arrive through onGesture.
     */
    override fun onMotionEvent(event: MotionEvent) {
        if (injectingSwipe) return
        gestures?.onTouchEvent(event)
    }

    /**
     * Hand a gesture's command to NVDA. Python owns which command a gesture means and how it is
     * named; the Android work comes back through ReaderBridge.run.
     */
    private fun runNvdaCommand(commandId: String): Boolean {
        try {
            Python.getInstance().getModule("reader").callAttr("run_command", commandId)
            return true
        } catch (t: Throwable) {
            Log.e(TAG, "run_command failed: " + commandId, t)
            return false
        }
    }

    /** Called by ReaderBridge from Python, on the gesture thread. */
    fun runCommand(actionId: String): Boolean {
        val handler = navHandler ?: return false
        handler.post {
            try {
                runGestureAction(actionId)
            } catch (t: Throwable) {
                Log.e(TAG, "command failed: " + actionId, t)
            }
        }
        return true
    }

    /**
     * Run the action a gesture is assigned to. Everything happens on the navigation thread, because
     * a gesture callback must return quickly or Android drops the next touch.
     */
    private fun runGestureAction(actionId: String) {
        when (actionId) {
            "PREVIOUS" -> moveFocus(false)
            "NEXT" -> moveFocus(true)
            "PERFORM_CLICK" -> performOnFocus(AccessibilityNodeInfo.ACTION_CLICK)
            "PERFORM_LONG_CLICK" -> performOnFocus(AccessibilityNodeInfo.ACTION_LONG_CLICK)
            "PERFORM_DOUBLE_CLICK" -> {
                performOnFocus(AccessibilityNodeInfo.ACTION_CLICK)
                Thread.sleep(120)
                performOnFocus(AccessibilityNodeInfo.ACTION_CLICK)
            }
            "FIRST_IN_SCREEN" -> focusItem(0)
            "LAST_IN_SCREEN" -> focusItem(-1)
            "PREV_CONTAINER" -> moveContainer(false)
            "NEXT_CONTAINER" -> moveContainer(true)
            "PREVIOUS_WINDOW" -> cycleWindow(false)
            "NEXT_WINDOW" -> cycleWindow(true)
            "SCROLL_FORWARD" -> scroll(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            "SCROLL_BACK" -> scroll(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            "SCROLL_UP" -> scroll(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id)
            "SCROLL_DOWN" -> scroll(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id)
            "SCROLL_LEFT" -> scroll(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id)
            "SCROLL_RIGHT" -> scroll(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id)
            "HOME" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "BACK" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "OVERVIEW" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "NOTIFICATIONS" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            "QUICK_SETTINGS" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            "READ_FROM_TOP" -> startSayAll(fromStart = true)
            "SAY_ALL_FROM_CURRENT" -> startSayAll(fromStart = false)
            "READ_FROM_CURRENT" -> {
                val focused = currentFocused()
                if (focused == null) say(noElement) else say(describeNode(focused))
            }
            "REPEAT_LAST_PHRASE" -> if (lastSpoken.isNotEmpty()) say(lastSpoken)
            "SPELL_LAST_PHRASE" -> spellLastPhrase()
            "PAUSE_OR_RESUME_FEEDBACK" -> togglePause()
            "TOGGLE_VOICE_FEEDBACK" -> {
                voiceFeedback = !voiceFeedback
                say(if (voiceFeedback) voiceOn else voiceOff)
            }
            "OPEN_NVDA_MENU" -> openNvdaMenu()
            "SELECT_NEXT_SETTING" -> ring?.next()
            "SELECT_PREVIOUS_SETTING" -> ring?.previous()
            "SELECTED_SETTING_NEXT_ACTION" -> ring?.change(true)
            "SELECTED_SETTING_PREVIOUS_ACTION" -> ring?.change(false)
            "ANNOUNCE_CURRENT_TIME_AND_DATE" -> say(clockText())
            "ANNOUNCE_BATTERY_STATE" -> say(batteryText())
            "REPORT_FOCUS" -> {
                val focused = currentFocused()
                if (focused == null) say(noElement) else say(describeNode(focused))
            }
            "READ_CLIPBOARD" -> say(clipboardText() ?: getString(R.string.reader_clipboard_empty))
            // The log leaves the app only when the user asks for it, and says where it went.
            "EXPORT_LOG" -> say(DiagnosticLog.exportToDownloads(this))
            "COPY_LAST_SPOKEN" -> copyLastSpoken()
            "READ_CURRENT_LINE" -> {
                val focused = currentFocused()
                val text = focused?.let { nodeText(it) }
                if (text.isNullOrBlank()) say(noElement) else say(limit(text))
            }
            "READ_SELECTION" -> say(selectionText() ?: getString(R.string.reader_no_selection))
            "ANNOUNCE_CURRENT_TITLE" -> {
                val active = safeWindows().firstOrNull { it.isActive }?.root
                if (active == null) say(noElement) else say(describeNode(active))
            }
            "INCREASE_VOLUME" -> adjustVolume(true)
            "DECREASE_VOLUME" -> adjustVolume(false)
            "COPY" -> performOnFocus(AccessibilityNodeInfo.ACTION_COPY)
            "CUT" -> performOnFocus(AccessibilityNodeInfo.ACTION_CUT)
            "PASTE" -> performOnFocus(AccessibilityNodeInfo.ACTION_PASTE)
            else -> {
                DiagnosticLog.add("gesture action not available here: " + actionId)
                say(unavailable)
            }
        }
    }

    /** NVDA's menu, opened from a gesture the same way its own command opens it. */
    private fun openNvdaMenu() {
        try {
            val intent = Intent(this, SettingsActivity::class.java)
            intent.putExtra(SettingsActivity.EXTRA_SECTION, SettingsActivity.SECTION_MENU)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (t: Throwable) {
            Log.e(TAG, "open menu failed", t)
        }
    }

    private fun performOnFocus(action: Int) {
        val node = currentFocused() ?: run {
            say(noElement)
            return
        }
        val done = try {
            node.performAction(action)
        } catch (t: Throwable) {
            Log.w(TAG, "action " + action + " failed", t)
            false
        }
        if (!done) say(noElement)
    }

    private fun focusItem(index: Int) {
        val items = collectItems()
        if (items.isEmpty()) {
            say(noElement)
            return
        }
        val target = if (index < 0) items.last() else items[index.coerceIn(0, items.lastIndex)]
        val slot = if (index < 0) items.lastIndex else index
        val label = describeNode(target)
        val earcon = playStopSound(target, slot, items.size)
        logStop(target, label, earcon, slot, items.size)
        val moved = try {
            target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        } catch (t: Throwable) {
            false
        }
        if (!moved) speak(label)
    }

    /**
     * Say all, the way NVDA does it: start at the current position, read each piece, move along,
     * and stop the moment the user interrupts.
     *
     * The content is the screen's text in reading order, from the same flattened item list the
     * object navigation uses. Reading runs on its own thread so a stopping gesture can arrive
     * while it is going, and Python owns the loop (reader.say_all), so the pacing follows the
     * audio sink rather than a guess.
     */
    private fun startSayAll(fromStart: Boolean) {
        val items = collectItems()
        if (items.isEmpty()) {
            say(noElement)
            return
        }
        val current = currentFocused()
        val focusIndex = if (current == null) -1 else items.indexOfFirst { it == current }
        val start = when {
            fromStart -> 0
            focusIndex >= 0 -> focusIndex
            else -> 0
        }
        val pieces = ArrayList<String>()
        for (index in start until items.size) {
            val text = describeNode(items[index])
            if (text.isNotBlank()) pieces.add(text)
        }
        if (pieces.isEmpty()) {
            say(noElement)
            return
        }
        val running = sayAllThread
        if (running != null && running.isAlive) return
        val payload = org.json.JSONArray(pieces).toString()
        sayAllThread = Thread({
            try {
                val result = Python.getInstance().getModule("reader")
                    .callAttr("say_all", payload).toString()
                DiagnosticLog.add("say all: " + result)
            } catch (t: Throwable) {
                DiagnosticLog.add("say all failed: " + t)
            }
        }, SAY_ALL_THREAD_NAME).also { it.start() }
    }

    /** The text on screen in reading order, for the review cursor and say all. */
    fun reviewContentJson(): String {
        val items = collectItems()
        val texts = ArrayList<String>(items.size)
        for (item in items) {
            val text = describeNode(item)
            if (text.isNotBlank()) texts.add(text)
        }
        return org.json.JSONArray(texts).toString()
    }

    private fun moveContainer(forward: Boolean) {
        val current = currentFocused() ?: run {
            say(noElement)
            return
        }
        val next = if (forward) {
            var child = if (current.childCount > 0) current.getChild(0) else null
            var depth = 0
            while (child != null && !isActionable(child) && depth < MAX_CLIMB) {
                child = if (child.childCount > 0) child.getChild(0) else null
                depth++
            }
            child
        } else {
            var parent = current.parent
            var depth = 0
            while (parent != null && !isActionable(parent) && depth < MAX_CLIMB) {
                parent = parent.parent
                depth++
            }
            parent
        }
        if (next == null) {
            say(noElement)
            return
        }
        if (!next.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)) {
            speak(describeNode(next))
        }
    }

    private fun cycleWindow(forward: Boolean) {
        val windows = safeWindows()
        if (windows.size < 2) {
            say(noElement)
            return
        }
        val activeIndex = windows.indexOfFirst { it.isActive }
        val nextIndex = if (activeIndex < 0) 0 else
            (activeIndex + (if (forward) 1 else -1) + windows.size) % windows.size
        val root = windows[nextIndex].root ?: return
        val items = collectItems()
        val first = items.firstOrNull { item ->
            var parent = item.parent
            var found = false
            var depth = 0
            while (parent != null && depth < MAX_CLIMB) {
                if (parent == root) {
                    found = true
                    break
                }
                parent = parent.parent
                depth++
            }
            found
        }
        if (first == null) {
            speak(describeNode(root))
            return
        }
        if (!first.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)) {
            speak(describeNode(first))
        }
    }

    /** Which way the content is asked to move. */
    private enum class ScrollDirection { UP, DOWN, LEFT, RIGHT }

    /**
     * Scroll what the user is on.
     *
     * Two things made the two-finger swipes dead on the phone. The directional actions (scroll
     * up, down, left and right) are supported by only a minority of views: a list answers
     * forward and backward, a pager answers left and right, and asking a list to "scroll up"
     * simply returns false. And on a home screen there is often no scrollable node at all, so
     * the old code had nothing to ask in the first place and said "nothing to scroll".
     *
     * So this tries, in order: the nearest scrollable node for the direction asked; the action
     * that kind of view actually declares; then the window root, because a launcher puts its
     * pager actions there. If a page still has not moved, a horizontal swipe is sent as a real
     * touch, which is the only thing a home screen understands. A vertical swipe with nothing
     * to scroll is left to the system on purpose: that is how the notification shade opens.
     */
    private fun scroll(action: Int) {
        val direction = when (action) {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id -> ScrollDirection.UP
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id -> ScrollDirection.UP
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id -> ScrollDirection.DOWN
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id -> ScrollDirection.DOWN
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id -> ScrollDirection.LEFT
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id -> ScrollDirection.RIGHT
            else -> ScrollDirection.DOWN
        }
        scrollIn(direction)
    }

    private fun scrollIn(direction: ScrollDirection) {
        val containers = scrollContainers()
        val actions = scrollActions(direction)
        val roots = windowRoots()
        // One line saying what the search actually saw. Without it a report says "no node would
        // scroll" and leaves us unable to tell an empty window list from a window with nothing
        // scrollable in it, which are two completely different bugs.
        val focused = try {
            currentFocused()
        } catch (t: Throwable) {
            null
        }
        val activeId = try {
            rootInActiveWindow?.windowId
        } catch (t: Throwable) {
            null
        }
        DiagnosticLog.add(
            "scroll " + direction + " search: windows=" + safeWindows().size +
                " roots=" + roots.size +
                " active=" + (activeId ?: -1) +
                " focused=" + (focused?.let { describeNodeForLog(it) } ?: "none") +
                " candidates=" + containers.size +
                " classes=" + containers.take(5).joinToString(",") { describeNodeForLog(it) },
        )

        // The active window's nodes first. An action on a node that belongs to another window is
        // refused, and the search can easily pick up a scrollable from the status bar or a
        // leftover window, which would look exactly like "the scroll view refuses to scroll".
        val ordered = (containers + roots).sortedBy { node ->
            if (activeId == null || nodeWindowId(node) == activeId) 0 else 1
        }

        var attempts = 0
        for (candidate in ordered) {
            if (attempts >= MAX_SCROLL_ATTEMPTS) break
            attempts++
            // A node from an earlier search can be stale by the time the action is sent, and a
            // stale node refuses everything without saying why.
            try {
                candidate.refresh()
            } catch (t: Throwable) {
            }
            for (action in actions) {
                val done = try {
                    candidate.performAction(action)
                } catch (t: Throwable) {
                    false
                }
                DiagnosticLog.add(
                    "scroll " + direction + " try " + describeNodeForLog(candidate) +
                        " action=" + action + " -> " + done,
                )
                if (done) {
                    afterScroll()
                    return
                }
            }
            // The scroller is often a child of the node that looks scrollable: a ScrollView that
            // wraps the RecyclerView which really moves.
            val child = firstScrollableChild(candidate)
            if (child != null) {
                for (action in actions) {
                    val done = try {
                        child.performAction(action)
                    } catch (t: Throwable) {
                        false
                    }
                    DiagnosticLog.add(
                        "scroll " + direction + " try child " + describeNodeForLog(child) +
                            " action=" + action + " -> " + done,
                    )
                    if (done) {
                        afterScroll()
                        return
                    }
                }
            }
        }
        DiagnosticLog.add("scroll " + direction + " no candidate accepted any scroll action")

        // Nothing answered. A page turn is done with a swipe, because that is the only thing a
        // home screen understands. Vertically the swipe is only sent when there was real content
        // to scroll and it refused: with nothing to scroll, a made-up swipe would do something
        // the user did not ask for.
        val worthSwiping = direction == ScrollDirection.LEFT ||
            direction == ScrollDirection.RIGHT ||
            containers.isNotEmpty()
        if (worthSwiping) {
            // The user's own two-finger gesture is still in the touch pipeline when this runs.
            // Injecting straight away makes the system cancel one of the two touches, which is
            // exactly what the log showed. Let the fingers lift first, then swipe.
            navHandler?.postDelayed({
                if (injectSwipe(direction)) {
                    DiagnosticLog.add("scroll " + direction + " sent as a swipe, no node would scroll")
                    afterScroll()
                } else {
                    DiagnosticLog.add("scroll " + direction + " swipe could not be sent")
                    say(noScroll)
                }
            }, SWIPE_DELAY_MS)
            return
        }

        DiagnosticLog.add(
            "scroll " + direction + " nothing to scroll, containers=" + containers.size,
        )
        say(noScroll)
    }

    /**
     * The nodes that can really scroll, nearest first: the focused element's scrollable ancestor,
     * then the first scrollable node on screen.
     */
    private fun scrollContainers(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        fun add(node: AccessibilityNodeInfo?) {
            if (node != null && !out.contains(node)) out.add(node)
        }

        val focused = try {
            currentFocused()
        } catch (t: Throwable) {
            null
        }
        add(focused?.let { findScrollContainer(it) })
        for (item in collectItems()) {
            val container = findScrollContainer(item)
            if (container != null) {
                add(container)
                if (out.size >= MAX_SCROLL_CANDIDATES) break
            }
        }
        // Nothing on the focus path scrolls. Walk the tree itself: a launcher keeps its pager in
        // a node that is neither the focused element nor one of its ancestors, so the search
        // above cannot see it, and a pager is the only thing that can turn a home screen page.
        for (window in safeWindows()) {
            val root = try {
                window.root
            } catch (t: Throwable) {
                null
            } ?: continue
            collectScrollables(root, out, 0, intArrayOf(0))
            if (out.size >= MAX_SCROLL_CANDIDATES) break
        }
        if (out.isEmpty()) {
            // No interactive window gave us anything. The active window is the last chance, and
            // it is the same tree the reader is already reading elements out of.
            val active = try {
                rootInActiveWindow
            } catch (t: Throwable) {
                null
            }
            if (active != null) collectScrollables(active, out, 0, intArrayOf(0))
        }
        return out
    }

    /** Bounded walk for nodes that can scroll or that look like a pager. */
    private fun collectScrollables(
        node: AccessibilityNodeInfo,
        out: MutableList<AccessibilityNodeInfo>,
        depth: Int,
        budget: IntArray,
    ) {
        if (depth >= MAX_SCROLL_SEARCH_DEPTH || out.size >= MAX_SCROLL_CANDIDATES) return
        val name = try {
            node.className?.toString().orEmpty()
        } catch (t: Throwable) {
            ""
        }
        val pager = looksLikePager(node)
        val scrollable = try {
            node.isScrollable
        } catch (t: Throwable) {
            false
        }
        // Some views answer a scroll action without ever setting the scrollable flag, which is
        // how a list could say "no node would scroll" while it scrolled perfectly well for a
        // finger. The declared actions are the honest answer, so they are checked too.
        val declaresScroll = try {
            node.actionList.any { action ->
                val id = action.id
                id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id ||
                    id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id ||
                    id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id ||
                    id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id ||
                    id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id ||
                    id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id
            }
        } catch (t: Throwable) {
            false
        }
        if ((scrollable || pager || declaresScroll) && !out.contains(node)) out.add(node)
        for (index in 0 until node.childCount) {
            if (budget[0] >= MAX_NODES || out.size >= MAX_SCROLL_CANDIDATES) return
            val child = try {
                node.getChild(index)
            } catch (t: Throwable) {
                null
            } ?: continue
            budget[0]++
            collectScrollables(child, out, depth + 1, budget)
        }
    }

    /**
     * The window roots, asked after the scrollable nodes. A launcher usually keeps its pager
     * actions on the workspace root rather than on any child.
     */
    private fun windowRoots(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        // The active window first: it is the one the user is looking at, and it is the only root
        // that exists when the interactive window list comes back empty.
        val active = try {
            rootInActiveWindow
        } catch (t: Throwable) {
            null
        }
        if (active != null) out.add(active)
        for (window in safeWindows()) {
            val root = try {
                window.root
            } catch (t: Throwable) {
                null
            } ?: continue
            if (!out.contains(root)) out.add(root)
        }
        return out
    }

    /**
     * The actions to try for a direction, most specific first. A list declares forward and
     * backward rather than up and down, so both are tried for a vertical move; a pager is the
     * same story horizontally.
     */
    private fun scrollActions(direction: ScrollDirection): List<Int> = when (direction) {
        ScrollDirection.UP -> listOf(
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id,
            AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_UP.id,
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id,
        )
        ScrollDirection.DOWN -> listOf(
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id,
            AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_DOWN.id,
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id,
        )
        // A home screen is a pager, not a scroller. A launcher refuses the scroll actions and
        // answers the page actions, which exist for exactly this: turning a page.
        ScrollDirection.LEFT -> listOf(
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id,
            AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_LEFT.id,
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id,
        )
        ScrollDirection.RIGHT -> listOf(
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id,
            AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_RIGHT.id,
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id,
        )
    }

    /**
     * Send a real swipe, the way a finger would.
     *
     * Android's own gesture injection is used, so the app receives an ordinary touch and does
     * whatever it does for a swipe: a launcher turns the page, a list scrolls. While it is in
     * flight the service ignores gestures, because the swipe comes back through the same touch
     * pipeline and would otherwise be taken as a navigation command.
     */
    private fun injectSwipe(direction: ScrollDirection): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N) return false
        val metrics = resources.displayMetrics
        val centreX = metrics.widthPixels / 2f
        // Below the status bar and above the navigation bar, so the launcher cannot take the
        // swipe as a shade pull or a system gesture.
        val centreY = metrics.heightPixels * SWIPE_CENTRE_Y
        val reach = metrics.widthPixels * SWIPE_REACH
        val (deltaX, deltaY) = when (direction) {
            ScrollDirection.UP -> 0f to -reach
            ScrollDirection.DOWN -> 0f to reach
            ScrollDirection.LEFT -> -reach to 0f
            ScrollDirection.RIGHT -> reach to 0f
        }
        val path = Path().apply {
            moveTo(centreX - deltaX / 2f, centreY - deltaY / 2f)
            lineTo(centreX + deltaX / 2f, centreY + deltaY / 2f)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, SWIPE_MS)
        val description = GestureDescription.Builder().addStroke(stroke).build()
        injectingSwipe = true
        val dispatched = try {
            dispatchGesture(
                description,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        DiagnosticLog.add("scroll swipe completed " + direction)
                        releaseSwipeGuard()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        DiagnosticLog.add("scroll swipe cancelled by the system " + direction)
                        releaseSwipeGuard()
                    }
                },
                null,
            )
        } catch (t: Throwable) {
            DiagnosticLog.add("scroll swipe failed: " + t)
            false
        }
        if (!dispatched) {
            injectingSwipe = false
            return false
        }
        // Belt and braces: a callback that never arrives must not leave gestures switched off.
        holdSwipeGuard(SWIPE_MS + SWIPE_GUARD_MS)
        return true
    }

    private fun releaseSwipeGuard() {
        // The gesture's own events are still in the pipeline when the callback lands, so the
        // guard is held a little longer than the swipe itself.
        holdSwipeGuard(SWIPE_GUARD_MS)
    }

    private fun holdSwipeGuard(delay: Long) {
        val handler = navHandler
        if (handler == null) {
            // No thread to schedule on: drop the guard now rather than leaving gestures dead.
            injectingSwipe = false
            return
        }
        handler.postDelayed({ injectingSwipe = false }, delay)
    }

    /**
     * After a scroll the focused element is often gone from the screen. Put focus on the first
     * thing now visible and say it, the way a reader does when a list moves; when the old element
     * is still there, stay quiet and let the app speak for itself.
     */
    private fun afterScroll() {
        navHandler?.postDelayed({
            val focused = currentFocused()
            val stillVisible = try {
                focused?.isVisibleToUser ?: false
            } catch (t: Throwable) {
                false
            }
            if (stillVisible) return@postDelayed
            val first = collectItems().firstOrNull() ?: return@postDelayed
            val moved = try {
                first.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
            } catch (t: Throwable) {
                false
            }
            if (!moved) speak(describeNode(first))
        }, SCROLL_SETTLE_MS)
    }

    private fun spellLastPhrase() {
        if (lastSpoken.isEmpty()) {
            say(noElement)
            return
        }
        say(lastSpoken.map { it.toString() }.joinToString(" "))
    }

    private fun togglePause() {
        try {
            val result = Python.getInstance().getModule("reader").callAttr("toggle_pause").toString()
            say(if (result == "paused") paused else resumed)
        } catch (t: Throwable) {
            Log.e(TAG, "toggle_pause failed", t)
        }
    }

    private fun adjustVolume(up: Boolean) {
        val manager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        manager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
            0,
        )
        val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val now = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
        say(volumeLabel + ": " + (now * 100 / max))
    }

    private fun clockText(): String {
        val format = SimpleDateFormat("EEEE d MMMM yyyy HH:mm", Locale.getDefault())
        return timeLabel + ": " + format.format(Date())
    }

    private fun batteryText(): String {
        val status = try {
            registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (t: Throwable) {
            null
        }
        val level = status?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = status?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (level < 0 || scale <= 0) return batteryLabel + ": ?"
        return batteryLabel + ": " + (level * 100 / scale)
    }

    /** Speak a message the user asked for, even if it repeats the last one. */
    private fun say(text: String) {
        lastSpoken = text
        if (!voiceFeedback) return
        try {
            speech?.stop()
        } catch (t: Throwable) {
            Log.w(TAG, "stop failed", t)
        }
        try {
            Python.getInstance().getModule("reader").callAttr("on_focus", text)
        } catch (t: Throwable) {
            Log.e(TAG, "on_focus failed", t)
        }
    }

    private fun requestMove(forward: Boolean) {
        navHandler?.post {
            try {
                moveFocus(forward)
            } catch (t: Throwable) {
                Log.e(TAG, "moveFocus failed", t)
            }
        }
    }

    private fun moveFocus(forward: Boolean) {
        var items = collectItems()
        if (items.isEmpty()) return

        val current = currentFocused()
        var index = if (current == null) -1 else items.indexOfFirst { it == current }
        var targetIndex = when {
            index < 0 -> if (forward) 0 else items.lastIndex
            forward -> index + 1
            else -> index - 1
        }

        if (targetIndex !in items.indices) {
            val anchor = items.getOrNull(index.coerceIn(0, items.lastIndex)) ?: return
            val scroller = findScrollContainer(anchor) ?: return
            val action = if (forward) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            } else {
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            if (!scroller.performAction(action)) return

            Thread.sleep(SCROLL_SETTLE_MS)

            items = collectItems()
            if (items.isEmpty()) return
            val after = currentFocused()
            index = if (after == null) -1 else items.indexOfFirst { it == after }
            targetIndex = when {
                index < 0 -> if (forward) 0 else items.lastIndex
                forward -> index + 1
                else -> index - 1
            }
            if (targetIndex !in items.indices) return
        }

        val target = items[targetIndex]
        val label = describeNode(target)
        // One line per stop: class, window, package, role, heading level, position in its list,
        // percentage, what the app calls the role, how long the words actually spoken were, how
        // long the node's own label was, which tone played, where the node sits and whether it can
        // be acted on. Never the words themselves, so the promise that the log holds no screen
        // text still holds.
        val earcon = playStopSound(target, targetIndex, items.size)
        logStop(target, label, earcon, targetIndex, items.size)
        val moved = try {
            target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        } catch (t: Throwable) {
            false
        }
        Log.i(TAG, "move forward=" + forward + " [" + classNameOf(target) + "] -> " + label + " focus=" + moved)
        if (!moved) {
            speak(label)
        }
    }

    private fun currentFocused(): AccessibilityNodeInfo? {
        for (window in safeWindows()) {
            val root = window.root ?: continue
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
            if (focused != null) return focused
        }
        return null
    }

    private fun collectItems(): List<AccessibilityNodeInfo> {
        val items = ArrayList<AccessibilityNodeInfo>()
        val budget = intArrayOf(0)
        for (window in safeWindows()) {
            val root = try {
                window.root
            } catch (t: Throwable) {
                null
            } ?: continue
            val inWindow = ArrayList<AccessibilityNodeInfo>()
            collect(root, inWindow, false, 0, budget)
            items.addAll(sortedByPosition(inWindow))
        }
        return items
    }

    /**
     * The stops of one window in the order they appear on the screen: top to bottom, then left to
     * right.
     *
     * An app's tree order is not what a person sees. Android's settings pages keep the toolbar
     * after the scrolling content in the tree, so next walked to the bottom of the page and then
     * jumped back up to the back arrow at the top. Sorting is per window and never across windows,
     * so a dialog still comes where its window comes in the list, and the sort is stable with the
     * tree order kept for anything that has no bounds yet.
     */
    private fun sortedByPosition(nodes: List<AccessibilityNodeInfo>): List<AccessibilityNodeInfo> {
        if (nodes.size < 2) return nodes
        val bounds = HashMap<AccessibilityNodeInfo, Rect>(nodes.size)
        for (node in nodes) {
            val rect = Rect()
            val placed = try {
                node.getBoundsInScreen(rect)
                !rect.isEmpty
            } catch (t: Throwable) {
                false
            }
            if (placed) bounds[node] = rect
        }
        // Nothing has been laid out yet: leave the tree order alone rather than invent one.
        if (bounds.size < 2) return nodes
        val order = HashMap<AccessibilityNodeInfo, Int>(nodes.size)
        nodes.forEachIndexed { index, node -> order[node] = index }
        return nodes.sortedWith(
            compareBy(
                { node -> bounds[node]?.top ?: Int.MAX_VALUE },
                { node -> bounds[node]?.left ?: Int.MAX_VALUE },
                { node -> order[node] ?: 0 },
            ),
        )
    }

    private fun collect(
        node: AccessibilityNodeInfo,
        out: MutableList<AccessibilityNodeInfo>,
        insideActionable: Boolean,
        depth: Int,
        budget: IntArray
    ) {
        if (depth >= MAX_SEARCH_DEPTH) return
        if (!node.isVisibleToUser) return
        if (isStatusBarItem(node)) return

        val actionable = isActionable(node)
        var added = false
        if (actionable) {
            // An actionable node inside an actionable one is the same control seen twice: a
            // settings row that is clickable contains a checkable Switch, and both used to become
            // stops, so the row was announced and then the switch on its own. The outermost
            // control wins, and the row already reads the switch's words and state.
            if (!insideActionable) {
                // A control with nothing to say and no role to say it with is a layout handler,
                // not a stop: three of them in a row read as three silent stops, which a blind
                // user cannot tell from a crash. The words are looked for one level deeper first,
                // because a clickable row often keeps its text in a child that is clickable too.
                val speaksSomething = ownLabel(node) != null ||
                    labelBelow(node) != null ||
                    roleTokenOf(node) != null ||
                    node.isCheckable ||
                    node.isEditable ||
                    hasRange(node)
                if (speaksSomething) {
                    addItem(out, node)
                    added = true
                    if (ownLabel(node) == null) {
                        DiagnosticLog.add("items: words found below: " + describeNodeForLog(node))
                    }
                } else {
                    DiagnosticLog.add(
                        "items: skipped an empty container: " + describeNodeForLog(node) +
                            " children=" + node.childCount +
                            " first=" + childSummary(node),
                    )
                }
            }
        } else if (!insideActionable && ownLabel(node) != null) {
            if (looksLikeAggregate(node)) {
                // The node's words are only its children's words. Focusing it reads the whole
                // block as one lump, and the children are already stops of their own.
                DiagnosticLog.add("items: skipped a container: " + describeNodeForLog(node))
            } else {
                addItem(out, node)
                added = true
            }
        }

        for (index in 0 until node.childCount) {
            if (budget[0] >= MAX_NODES) return
            val child = try {
                node.getChild(index)
            } catch (t: Throwable) {
                null
            } ?: continue
            budget[0]++
            // Only a stop that was actually added hides what is inside it. A skipped container
            // leaves its children to be stops of their own, which is how a silent row is replaced
            // by the words it was hiding.
            collect(child, out, insideActionable || added, depth + 1, budget)
        }
    }

    /**
     * True when a node is only a wrapper around other stops: it carries words of its own, but they
     * are the words of the labelled nodes inside it. Focusing such a node reads the whole block in
     * one lump, which is what makes a screen feel like it is being announced as a single item.
     *
     * Only ever asked about nodes that are not actionable, because a clickable row that gathers
     * its children's words is exactly one stop and must stay that way.
     */
    private fun looksLikeAggregate(node: AccessibilityNodeInfo): Boolean {
        val own = ownLabel(node) ?: return false
        val labels = ArrayList<String>()
        gatherChildLabels(node, labels, 0, intArrayOf(0))
        if (labels.size < 2) return false
        // Many labelled children: a container, whatever its own words say.
        if (labels.size >= MAX_AGGREGATE_CHILDREN) return true
        return labels.all { own.contains(it) }
    }

    private fun gatherChildLabels(
        node: AccessibilityNodeInfo,
        out: MutableList<String>,
        depth: Int,
        budget: IntArray
    ) {
        if (depth >= MAX_AGGREGATE_DEPTH || budget[0] >= MAX_NODES || out.size >= MAX_AGGREGATE_CHILDREN) return
        for (index in 0 until node.childCount) {
            val child = try {
                node.getChild(index)
            } catch (t: Throwable) {
                null
            } ?: continue
            budget[0]++
            val label = ownLabel(child)
            if (label != null) {
                out.add(label)
                if (out.size >= MAX_AGGREGATE_CHILDREN) return
            }
            gatherChildLabels(child, out, depth + 1, budget)
        }
    }

    /**
     * Add a stop unless it repeats the one just added.
     *
     * A labelled container and the labelled text inside it are one thing to a reader, and both
     * used to be added, which read the same paragraph twice. The check is narrow on purpose: the
     * previous stop must be an ancestor of this one and carry the same label, so two sibling rows
     * that happen to say the same word both survive.
     */
    private fun addItem(out: MutableList<AccessibilityNodeInfo>, node: AccessibilityNodeInfo) {
        val previous = out.lastOrNull()
        if (previous != null && isAncestorOf(previous, node)) {
            val label = ownLabel(node)
            if (label != null && label == ownLabel(previous)) {
                DiagnosticLog.add("items: skipped a repeated label: " + label)
                return
            }
        }
        out.add(node)
    }

    private fun isAncestorOf(candidate: AccessibilityNodeInfo, node: AccessibilityNodeInfo): Boolean {
        var parent = try {
            node.parent
        } catch (t: Throwable) {
            null
        }
        var climbed = 0
        while (parent != null && climbed < MAX_CLIMB) {
            if (parent == candidate) return true
            parent = try {
                parent.parent
            } catch (t: Throwable) {
                null
            }
            climbed++
        }
        return false
    }

    private fun findScrollContainer(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var ancestor: AccessibilityNodeInfo? = node
        var climbed = 0
        while (ancestor != null && climbed < MAX_CLIMB) {
            if (ancestor.isScrollable) return ancestor
            ancestor = ancestor.parent
            climbed++
        }
        return null
    }

    /**
     * The status bar shows the clock, the battery and the signal. Those belong to the notification
     * shade, not to touch exploration, so they stay silent until the shade is actually open.
     */
    private fun isStatusBarItem(node: AccessibilityNodeInfo): Boolean {
        val window = try {
            node.window
        } catch (t: Throwable) {
            null
        } ?: return false

        if (window.type != AccessibilityWindowInfo.TYPE_SYSTEM) return false

        val bounds = Rect()
        window.getBoundsInScreen(bounds)
        val limit = resources.displayMetrics.heightPixels / STATUS_BAR_DIVISOR
        // Only the strip along the top is the status bar. The navigation bar sits at the bottom
        // and must stay reachable: back, home and recents are how the user gets out of anything.
        return bounds.height() < limit && bounds.top < limit
    }

    private fun safeWindows(): List<AccessibilityWindowInfo> = try {
        windows ?: emptyList()
    } catch (t: Throwable) {
        emptyList()
    }

    /**
     * Typing echo. Android gives us the field's text, so we work out what was typed and hand the
     * characters to NVDA, which owns the echo rules: characters, whole words, and in which fields.
     */
    private fun announceTyping(event: AccessibilityEvent) {
        if (event.isPassword) {
            typingTracker.reset()
            return
        }

        val newText = event.text?.firstOrNull()?.toString().orEmpty()
        val key = event.windowId.toString() + ":" + event.className
        val change = typingTracker.update(key, event.beforeText?.toString(), newText)

        if (change.isEmpty) return

        val typed = if (change.inserted.isNotEmpty()) {
            change.inserted
        } else {
            // A backspace tells NVDA to drop the last character from its typed-word buffer.
            BACKSPACE.repeat(minOf(change.deleted.length, MAX_TYPING_ECHO))
        }

        if (typed.isNotEmpty() && typed != BACKSPACE) {
            lastTypedChar = typed.last()
            lastTypedAt = System.currentTimeMillis()
        }
        Log.i(TAG, "typing echo length=" + typed.length)
        try {
            Python.getInstance().getModule("reader").callAttr("on_typed", typed)
        } catch (t: Throwable) {
            Log.e(TAG, "on_typed failed", t)
        }
    }

    /**
     * The caret moved, or text was selected or unselected.
     *
     * NVDA announces both: the character or word the caret passes over, and the text a selection
     * covers. Typing is already announced by the typing echo, so a caret step that is simply the
     * echo of the character just typed is skipped rather than said twice.
     */
    private fun onSelectionChanged(event: AccessibilityEvent) {
        val node = event.source ?: return
        if (node.isPassword) return
        val content = nodeText(node) ?: return

        var start = event.fromIndex
        var end = event.toIndex
        if (start < 0 || end < 0) {
            start = node.textSelectionStart
            end = node.textSelectionEnd
        }
        if (start < 0 || end < 0) return

        if (start != end) {
            val from = minOf(start, end).coerceIn(0, content.length)
            val to = maxOf(start, end).coerceIn(0, content.length)
            if (to <= from) return
            val chosen = content.substring(from, to)
            if (chosen == lastSelectionText) return
            lastSelectionText = chosen
            say(limit(chosen))
            return
        }

        lastSelectionText = ""
        if (!echoCharacters()) return
        // The character the caret just passed, the way a reader announces a caret step.
        val index = start - 1
        if (index !in content.indices) return
        val character = content[index]
        if (character.isWhitespace()) return
        val typedRecently = character == lastTypedChar &&
            System.currentTimeMillis() - lastTypedAt < TYPING_DEDUPE_MS
        if (typedRecently) return
        say(character.toString())
    }

    /** The editable text of a node, or its label when the node carries no text of its own. */
    private fun nodeText(node: AccessibilityNodeInfo): String? {
        node.text?.toString()?.let { if (it.isNotEmpty()) return it }
        node.contentDescription?.toString()?.let { if (it.isNotEmpty()) return it }
        return ownLabel(node)
    }

    /** NVDA's "Speak typed characters" setting, read from NVDA's config rather than kept here. */
    private fun echoCharacters(): Boolean = try {
        val values = org.json.JSONObject(
            Python.getInstance().getModule("reader").callAttr("get_settings").toString(),
        )
        values.optBoolean("echoChars", true)
    } catch (t: Throwable) {
        true
    }

    /** The clipboard's text, if it holds any. */
    private fun clipboardText(): String? = try {
        val manager = getSystemService(CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        val clip = manager?.primaryClip
        if (clip == null || clip.itemCount == 0) null else clip.getItemAt(0).coerceToText(this)?.toString()
    } catch (t: Throwable) {
        DiagnosticLog.add("clipboard read failed: " + t)
        null
    }

    /** NVDA's "copy last spoken information": put it back on the clipboard, no speech. */
    private fun copyLastSpoken() {
        if (lastSpoken.isEmpty()) {
            say(getString(R.string.reader_clipboard_empty))
            return
        }
        try {
            val manager = getSystemService(CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            manager?.setPrimaryClip(android.content.ClipData.newPlainText(CLIP_LABEL, lastSpoken))
            DiagnosticLog.add("copied last spoken, " + lastSpoken.length + " chars")
        } catch (t: Throwable) {
            DiagnosticLog.add("copy last spoken failed: " + t)
        }
    }

    /** The text currently selected in the focused field, if there is a selection. */
    private fun selectionText(): String? {
        val focused = currentFocused() ?: return null
        val text = nodeText(focused) ?: return null
        val start = focused.textSelectionStart
        val end = focused.textSelectionEnd
        if (start < 0 || end < 0 || start == end) return null
        val from = minOf(start, end).coerceIn(0, text.length)
        val to = maxOf(start, end).coerceIn(0, text.length)
        if (to <= from) return null
        return limit(text.substring(from, to))
    }

    /**
     * One tone for the stop a finger or a swipe has just landed on.
     *
     * The tone is chosen from the role, and its job is to arrive before the words: a button is a
     * click, a link two rising notes, a heading one longer low note. When the role has not changed
     * the tone is the quiet tick, because the same sound twice in a row says nothing. The first
     * and last stop of a screen, and entering or leaving a list, have their own sounds, which is
     * the information the words do not carry.
     */
    private fun playStopSound(node: AccessibilityNodeInfo, index: Int = -1, total: Int = -1): String {
        val role = roleTokenOf(node) ?: "plain"
        val inList = placementOf(node) != null
        val previousRole = lastStopRole
        val previousInList = lastStopInList
        lastStopRole = role
        lastStopInList = inList

        val now = SystemClock.elapsedRealtime()
        // A finger and the focus event it causes are one landing, not two.
        if (role == previousRole && now - lastStopSoundAt < SOUND_REPEAT_MS) return "-"
        lastStopSoundAt = now

        val res = when {
            index == 0 && total > 1 -> R.raw.earcon_first
            index > 0 && index == total - 1 -> R.raw.earcon_last
            inList && previousInList == false -> R.raw.earcon_list_enter
            previousInList == true && !inList -> R.raw.earcon_list_leave
            role == previousRole -> R.raw.earcon_tick
            else -> Earcons.resForRole(role)
        }
        val played = Earcons.play(res)
        // The name goes into the stop line, because the user cannot tell us which tone he heard.
        return when {
            !Earcons.isEnabled() -> "off"
            played -> Earcons.nameOf(res)
            else -> "-"
        }
    }

    /**
     * One line per stop, in the file log: what the node is, what was actually said, and which tone
     * came with it.
     *
     * `len` is the length of the text that reached the speech engine after any rescue, so a row
     * whose words were found in a child shows a real length instead of zero; `own` is the node's
     * own label, which is what the old `len` reported. The words themselves are never written,
     * only how many characters there were, so the promise that the log holds no screen text still
     * holds.
     */
    private fun logStop(
        node: AccessibilityNodeInfo,
        spoken: String?,
        earcon: String,
        index: Int = -1,
        total: Int = -1
    ) {
        try {
            DiagnosticLog.add(
                "stop: " + describeNodeForLog(node) +
                    " role=" + (roleTokenOf(node) ?: "-") +
                    " level=" + headingLevelOf(node).let { if (it > 0) it.toString() else "-" } +
                    " pos=" + positionTokenOf(node) +
                    " pct=" + percentOf(node).let { if (it >= 0) it.toString() else "-" } +
                    " rdesc=" + roleFromExtras(node).take(16).ifEmpty { "-" } +
                    " len=" + (spoken?.length ?: 0) +
                    " own=" + (ownLabel(node)?.length ?: 0) +
                    " earcon=" + earcon +
                    (if (index >= 0 && total > 0) " at=" + (index + 1) + "/" + total else "") +
                    " bounds=" + boundsOf(node) +
                    " clickable=" + flagOf(node) { it.isClickable } +
                    " focusable=" + flagOf(node) { it.isFocusable },
            )
            lastStopLoggedAt = SystemClock.elapsedRealtime()
        } catch (t: Throwable) {
            // A recycled node must never cost the user the words he was about to hear.
            Log.w(TAG, "stop log failed", t)
        }
    }

    /** Keep the tones at the speech volume NVDA holds, so the user has one volume, not two. */
    private fun refreshEarconVolume() {
        Earcons.setEnabled(SoundPrefs.enabled(this))
        Earcons.refreshFromReader()
    }

    /**
     * The volume keys, while a finger is on the screen.
     *
     * The reader speaks on the accessibility stream, and so do the navigation tones, so moving
     * that stream moves both together and neither fights the other. While a finger is down the
     * user is talking to the reader, so the keys are taken here and the media volume is left
     * alone; with the finger up the keys behave as they always did. The new level is spoken,
     * because a blind user cannot read a volume panel he is not touching.
     */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_UP && event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) {
            return false
        }
        if (!AndroidPrefs.volumeKeysWithFinger(this)) return false
        if (!fingerDown) return false
        if (event.action != KeyEvent.ACTION_DOWN) return true

        val direction = if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            AudioManager.ADJUST_RAISE
        } else {
            AudioManager.ADJUST_LOWER
        }
        adjustAccessibilityVolume(direction)
        return true
    }

    /** Move the reader's own stream, and say where it now is. */
    private fun adjustAccessibilityVolume(direction: Int) {
        val manager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        try {
            manager.adjustStreamVolume(AudioManager.STREAM_ACCESSIBILITY, direction, 0)
            val max = manager.getStreamMaxVolume(AudioManager.STREAM_ACCESSIBILITY).coerceAtLeast(1)
            val now = manager.getStreamVolume(AudioManager.STREAM_ACCESSIBILITY)
            val percent = (now * 100) / max
            DiagnosticLog.add("volume: accessibility " + now + "/" + max + " = " + percent + "%")
            say(getString(R.string.reader_volume_level, percent))
        } catch (t: Throwable) {
            Log.w(TAG, "accessibility volume change failed", t)
            DiagnosticLog.add("volume: change failed: " + t)
        }
    }

    /**
     * Covering the top of the phone silences the reader: the gesture means "be quiet now", and
     * speech that came back afterwards would undo it. The sensor is registered while the service
     * runs and unregistered with it, on the normal delay, with no wake lock: a covered sensor is
     * not a reason to keep the phone awake.
     */
    private fun startProximityWatch() {
        if (!AndroidPrefs.proximitySilence(this)) {
            DiagnosticLog.add("proximity: off in settings")
            return
        }
        if (proximityListener != null) return
        val manager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val sensor = try {
            manager.getDefaultSensor(Sensor.TYPE_PROXIMITY)
        } catch (t: Throwable) {
            null
        }
        if (sensor == null) {
            DiagnosticLog.add("proximity: this phone has no proximity sensor")
            return
        }
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val value = if (event.values.isNotEmpty()) event.values[0] else Float.NaN
                if (value.isNaN()) return
                // Sensors report either 0 and the maximum range, or a distance in centimetres;
                // anything below the maximum range is covered.
                val covered = value < sensor.maximumRange
                if (covered == proximityCovered) return
                proximityCovered = covered
                if (covered) {
                    DiagnosticLog.add("proximity: covered, speech stopped")
                    speech?.setMuted(true)
                } else {
                    DiagnosticLog.add("proximity: uncovered, speech back")
                    speech?.setMuted(false)
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        try {
            manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            proximityManager = manager
            proximityListener = listener
            DiagnosticLog.add("proximity: watching, range=" + sensor.maximumRange)
        } catch (t: Throwable) {
            Log.w(TAG, "proximity watch failed", t)
            DiagnosticLog.add("proximity: watch failed: " + t)
        }
    }

    private fun stopProximityWatch() {
        val manager = proximityManager
        val listener = proximityListener
        if (manager != null && listener != null) {
            try {
                manager.unregisterListener(listener)
            } catch (t: Throwable) {
                Log.w(TAG, "proximity unregister failed", t)
            }
        }
        proximityManager = null
        proximityListener = null
        proximityCovered = false
    }

    private fun speak(text: String?) {
        if (text.isNullOrBlank()) return
        lastSpoken = text
        if (!voiceFeedback) return
        if (isRepeat(text)) return

        // A new element interrupts whatever is still being spoken: the finger must win.
        stopStartSound()
        try {
            speech?.stop()
        } catch (t: Throwable) {
            Log.w(TAG, "stop failed", t)
        }

        try {
            Python.getInstance().getModule("reader").callAttr("on_focus", text)
        } catch (t: Throwable) {
            Log.e(TAG, "on_focus failed", t)
        }
    }

    /**
     * The element under the finger is often a container with no actions of its own. Climb to the
     * nearest ancestor that can be focused, and stop at a scrolling container so a list does not
     * turn into one announcement for the whole screen.
     */
    private fun findFocusTarget(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (isActionable(node)) return node

        var ancestor = node.parent
        var climbed = 0
        while (ancestor != null && climbed < MAX_CLIMB) {
            if (ancestor.isScrollable) break
            if (isActionable(ancestor)) return ancestor
            ancestor = ancestor.parent
            climbed++
        }

        return if (ownLabel(node) != null) node else null
    }

    /** Label, then role, then state: "Save, button" reads better than a bare word. */
    private fun describeNode(node: AccessibilityNodeInfo): String {
        val label = if (node.isPassword) {
            getString(R.string.reader_password)
        } else {
            ownLabel(node) ?: descendantText(node) ?: labelBelow(node)
        }

        val parts = ArrayList<String>(5)
        if (!label.isNullOrBlank()) parts.add(label)

        // A row that owns a switch is one stop now, so the switch's role and state have to be
        // read with the row, or "Shortcut, switch, on" turns into a bare "Shortcut".
        val innerSwitch = if (node.isCheckable) null else findCheckableDescendant(node, 0)

        // Some apps already say the role in the label. Saying it again is what made it read
        // "button, button": the element keeps its own words, and we only add what is missing.
        val roleName = roleNameOf(node) ?: innerSwitch?.let { roleNameOf(it) }
        if (roleName != null && !mentions(label, roleName)) {
            parts.add(roleTextOf(node) ?: roleName)
        } else if (parts.isEmpty() && node.isClickable) {
            parts.add(getString(R.string.reader_role_button))
        }

        val stateCarrier = if (node.isCheckable) node else innerSwitch
        if (stateCarrier != null) {
            val checked = getString(R.string.reader_state_checked)
            val unchecked = getString(R.string.reader_state_unchecked)
            if (!mentions(label, checked) && !mentions(label, unchecked)) {
                parts.add(if (stateCarrier.isChecked) checked else unchecked)
            }
        }
        // A tab says whether it is the one showing. Nothing else uses "selected" here, so a list
        // row does not start announcing a word it never did.
        if (roleTokenOf(node) == "tab" && node.isSelected) {
            parts.add(getString(R.string.reader_state_selected))
        }
        // Only a node that offers to expand or collapse can be either, which keeps the word off
        // every ordinary row.
        val expandState = expandStateOf(node)
        if (expandState != null) parts.add(expandState)
        if (!node.isEnabled && !mentions(label, getString(R.string.reader_state_disabled))) {
            parts.add(getString(R.string.reader_state_disabled))
        }
        // Position last, the way NVDA says it: name, role, state, then where it sits.
        val position = positionOf(node)
        if (position != null) parts.add(position)

        return limit(parts.joinToString(separator))
    }

    /** The switch or checkbox a row owns, if it owns one. Bounded, and never the row itself. */
    private fun findCheckableDescendant(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth >= MAX_STATE_SEARCH_DEPTH) return null
        for (index in 0 until node.childCount) {
            val child = try {
                node.getChild(index)
            } catch (t: Throwable) {
                null
            } ?: continue
            val checkable = try {
                child.isCheckable
            } catch (t: Throwable) {
                false
            }
            if (checkable) return child
            val deeper = findCheckableDescendant(child, depth + 1)
            if (deeper != null) return deeper
        }
        return null
    }

    /** Text of the children, used only when the node has no label of its own. */
    private fun descendantText(node: AccessibilityNodeInfo): String? {
        val parts = ArrayList<String>()
        gather(node, parts, 0, intArrayOf(0))
        return if (parts.isEmpty()) null else parts.joinToString(separator)
    }

    private fun gather(
        node: AccessibilityNodeInfo,
        parts: MutableList<String>,
        depth: Int,
        budget: IntArray
    ) {
        if (depth >= MAX_SEARCH_DEPTH) return

        for (index in 0 until node.childCount) {
            if (budget[0] >= MAX_NODES) return
            val child = try {
                node.getChild(index)
            } catch (t: Throwable) {
                null
            } ?: continue
            budget[0]++

            if (!child.isVisibleToUser) continue
            if (isActionable(child)) continue

            val label = ownLabel(child)
            if (label != null) parts.add(label)
            gather(child, parts, depth + 1, budget)
        }
    }

    /**
     * The first words anywhere below a node, including inside controls that gather() steps over.
     *
     * A clickable row whose text sits in a clickable child used to come out with no label at all,
     * which made a stop that said only its role: in Settings that was three stops in a row with
     * nothing in them. This is the last resort, after the node's own label and its plain children.
     */
    private fun labelBelow(node: AccessibilityNodeInfo): String? {
        val parts = ArrayList<String>(1)
        collectLabelBelow(node, parts, 0, intArrayOf(0))
        return parts.firstOrNull()
    }

    private fun collectLabelBelow(
        node: AccessibilityNodeInfo,
        out: MutableList<String>,
        depth: Int,
        budget: IntArray
    ) {
        if (out.isNotEmpty() || depth >= MAX_LABEL_DEPTH || budget[0] >= MAX_LABEL_NODES) return
        for (index in 0 until node.childCount) {
            if (out.isNotEmpty() || budget[0] >= MAX_LABEL_NODES) return
            val child = try {
                node.getChild(index)
            } catch (t: Throwable) {
                null
            } ?: continue
            budget[0]++
            val visible = try {
                child.isVisibleToUser
            } catch (t: Throwable) {
                false
            }
            if (!visible) continue
            val label = ownLabel(child)
            if (label != null) {
                out.add(label)
                return
            }
            collectLabelBelow(child, out, depth + 1, budget)
        }
    }

    /** The classes of the first few children, so a skipped container says what it was hiding. */
    private fun childSummary(node: AccessibilityNodeInfo): String {
        val names = ArrayList<String>(3)
        for (index in 0 until minOf(node.childCount, 3)) {
            val child = try {
                node.getChild(index)
            } catch (t: Throwable) {
                null
            } ?: continue
            names.add(classNameOf(child))
        }
        return if (names.isEmpty()) "none" else names.joinToString(",")
    }

    /** A dialog is read whole: its text and its buttons, in order, so nothing is left out. */
    private fun looksLikeDialog(node: AccessibilityNodeInfo, depth: Int): Boolean {
        if (depth > MAX_DIALOG_DEPTH) return false

        val name = node.className?.toString() ?: ""
        if (name.contains("Dialog") || name.contains("PopupWindow")) return true

        for (index in 0 until node.childCount) {
            val child = try {
                node.getChild(index)
            } catch (t: Throwable) {
                null
            } ?: continue
            if (looksLikeDialog(child, depth + 1)) return true
        }
        return false
    }

    private fun dialogBody(node: AccessibilityNodeInfo, title: String?): String? {
        val parts = ArrayList<String>()
        collectDialog(node, parts, title, 0, intArrayOf(0))
        return if (parts.isEmpty()) null else limit(parts.joinToString(separator), MAX_DIALOG_CHARS)
    }

    private fun collectDialog(
        node: AccessibilityNodeInfo,
        parts: MutableList<String>,
        title: String?,
        depth: Int,
        budget: IntArray
    ) {
        if (depth >= MAX_SEARCH_DEPTH + 2) return

        for (index in 0 until node.childCount) {
            if (budget[0] >= MAX_NODES) return
            val child = try {
                node.getChild(index)
            } catch (t: Throwable) {
                null
            } ?: continue
            budget[0]++

            if (!child.isVisibleToUser) continue

            val label = if (child.isPassword) getString(R.string.reader_password) else ownLabel(child)
            if (label != null && label != title && !parts.contains(label)) {
                parts.add(label)
            }
            collectDialog(child, parts, title, depth + 1, budget)
        }
    }

    private fun mentions(label: String?, word: String): Boolean =
        label != null && word.isNotEmpty() && label.contains(word)

    private fun ownLabel(node: AccessibilityNodeInfo): String? = firstNonBlank(
        node.contentDescription?.toString(),
        node.text?.toString(),
        node.hintText?.toString()
    )

    private fun isActionable(node: AccessibilityNodeInfo): Boolean =
        node.isClickable || node.isLongClickable || node.isCheckable || node.isEditable || hasRange(node)

    /**
     * A slider or a progress bar is a control even when nothing on it can be clicked: it carries a
     * range and answers "set progress". The volume panel's seek bar is exactly this case, and
     * without it a slider is not a stop at all and its percentage can never be heard.
     */
    private fun hasRange(node: AccessibilityNodeInfo): Boolean {
        val range = try {
            node.rangeInfo
        } catch (t: Throwable) {
            null
        }
        if (range != null) return true
        return try {
            node.actionList.any {
                it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id
            }
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * What a node is, as a stable token for the log: never a translated word, so a report from an
     * Arabic phone reads the same as one from an English phone.
     *
     * Order matters. A heading that is also clickable is a heading, a tab that is also checkable is
     * a tab, and an icon button stays a button rather than becoming an image.
     */
    private fun roleTokenOf(node: AccessibilityNodeInfo): String? {
        val name = try {
            node.className?.toString().orEmpty()
        } catch (t: Throwable) {
            ""
        }
        val described = roleFromExtras(node)
        if (isHeadingNode(node)) return "heading"
        if (name.contains("Link", true) || described.contains("link", true)) return "link"
        // Only a TabView is a tab: TabLayout and TabWidget are the strip that holds them.
        if (name.endsWith("TabView", true) || described.contains("tab", true)) return "tab"
        if (name.contains("SeekBar", true) || name.contains("Slider", true) ||
            described.contains("slider", true)
        ) {
            return "slider"
        }
        if (name.contains("ProgressBar", true) || described.contains("progress", true)) return "progress"
        if (name.contains("CheckBox", true)) return "checkbox"
        if (name.contains("RadioButton", true)) return "radio"
        if (name.contains("Switch", true) || name.contains("ToggleButton", true)) return "switch"
        if (name.contains("EditText", true) || node.isEditable) return "edit"
        // An image is only an image when nothing can be done with it; an ImageButton is a button.
        if (!node.isClickable && !name.contains("ImageButton", true) &&
            (name.contains("ImageView", true) || described.contains("image", true))
        ) {
            return "image"
        }
        if (name.endsWith("Button")) return "button"
        return null
    }

    /** The token above, in the phone's language, without a level or a percentage. */
    private fun roleNameOf(node: AccessibilityNodeInfo): String? = when (roleTokenOf(node)) {
        "heading" -> getString(R.string.reader_role_heading)
        "link" -> getString(R.string.reader_role_link)
        "tab" -> getString(R.string.reader_role_tab)
        "slider" -> getString(R.string.reader_role_slider)
        "progress" -> getString(R.string.reader_role_progress)
        "image" -> getString(R.string.reader_role_image)
        "checkbox" -> getString(R.string.reader_role_checkbox)
        "radio" -> getString(R.string.reader_role_radio)
        "switch" -> getString(R.string.reader_role_switch)
        "edit" -> getString(R.string.reader_role_edit)
        "button" -> getString(R.string.reader_role_button)
        else -> null
    }

    /**
     * The role as the user hears it, with the detail that belongs to it: a heading's level, a
     * slider's or a progress bar's percentage. Android gives no heading level of its own, so the
     * level is spoken only when the app publishes one in the node's extras; the rest of the time
     * the role is the plain word, which is what TalkBack says too.
     */
    private fun roleTextOf(node: AccessibilityNodeInfo): String? {
        val name = roleNameOf(node) ?: return null
        val token = roleTokenOf(node)
        if (token == "heading") {
            val level = headingLevelOf(node)
            if (level > 0) return getString(R.string.reader_role_heading_level, level)
            return name
        }
        if (token == "slider" || token == "progress") {
            val percent = percentOf(node)
            if (percent >= 0) {
                return if (token == "slider") {
                    getString(R.string.reader_role_slider_percent, percent)
                } else {
                    getString(R.string.reader_role_progress_percent, percent)
                }
            }
        }
        return name
    }

    /** A heading is a heading either by the node flag or by its place in a collection. */
    private fun isHeadingNode(node: AccessibilityNodeInfo): Boolean {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 28 && node.isHeading) return true
        } catch (t: Throwable) {
            // Older Android, or a node that refuses the call: fall through to the collection flag.
        }
        val item = try {
            node.collectionItemInfo
        } catch (t: Throwable) {
            null
        } ?: return false
        return try {
            item.isHeading
        } catch (t: Throwable) {
            false
        }
    }

    /** The heading level, when the app publishes one. Android's own API has no level at all. */
    private fun headingLevelOf(node: AccessibilityNodeInfo): Int {
        val extras = try {
            node.extras
        } catch (t: Throwable) {
            null
        } ?: return 0
        for (key in extras.keySet()) {
            val lower = key.lowercase()
            if (!lower.contains("heading") || !lower.contains("level")) continue
            when (val value = extras.get(key)) {
                is Int -> return value
                is String -> return value.toIntOrNull() ?: 0
                is Double -> return value.toInt()
                is Float -> return value.toInt()
            }
        }
        return 0
    }

    /** How far through its range a node sits, as a percentage. -1 when the range is unknown. */
    private fun percentOf(node: AccessibilityNodeInfo): Int {
        val range = try {
            node.rangeInfo
        } catch (t: Throwable) {
            null
        } ?: return -1
        if (range.type == AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INDETERMINATE) return -1
        if (range.type == AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT) {
            return range.current.toInt().coerceIn(0, 100)
        }
        val min = range.min
        val max = range.max
        if (max <= min) return -1
        val percent = ((range.current - min) * 100f / (max - min)).toInt()
        return percent.coerceIn(0, 100)
    }

    /**
     * Where a node sits in its collection. Android keeps the item's index on the item and the counts
     * on the container, so "3 of 12" needs both, and the two can be several levels apart.
     */
    private class Placement(val index: Int, val count: Int, val byColumn: Boolean)

    /** The node that carries the collection item: the node itself, or the first one below it. */
    private fun itemNodeOf(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val own = try {
            node.collectionItemInfo
        } catch (t: Throwable) {
            null
        }
        if (own != null) return node
        return descendantItemNode(node)
    }

    /**
     * A stop is often the clickable row wrapper while the collection item sits on a child, so the
     * search goes a few levels down. Bounded by node count, because a wide screen has hundreds.
     */
    private fun descendantItemNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var level = ArrayList<AccessibilityNodeInfo>()
        level.add(node)
        var depth = 0
        var visited = 0
        while (level.isNotEmpty() && depth < MAX_LABEL_DEPTH && visited < MAX_LABEL_NODES) {
            val next = ArrayList<AccessibilityNodeInfo>()
            for (current in level) {
                for (index in 0 until current.childCount) {
                    val child = try {
                        current.getChild(index)
                    } catch (t: Throwable) {
                        null
                    } ?: continue
                    visited++
                    if (visited >= MAX_LABEL_NODES) break
                    val visible = try {
                        child.isVisibleToUser
                    } catch (t: Throwable) {
                        false
                    }
                    if (!visible) continue
                    val info = try {
                        child.collectionItemInfo
                    } catch (t: Throwable) {
                        null
                    }
                    if (info != null) return child
                    next.add(child)
                }
            }
            level = next
            depth++
        }
        return null
    }

    /** The collection above an item: the counts live on the container, not on the item. */
    private fun collectionAbove(item: AccessibilityNodeInfo): AccessibilityNodeInfo.CollectionInfo? {
        var current = try {
            item.parent
        } catch (t: Throwable) {
            null
        }
        var depth = 0
        while (current != null && depth <= MAX_COLLECTION_ANCESTOR_DEPTH) {
            val info = try {
                current.collectionInfo
            } catch (t: Throwable) {
                null
            }
            if (info != null) return info
            current = try {
                current.parent
            } catch (t: Throwable) {
                null
            }
            depth++
        }
        return null
    }

    private fun placementOf(node: AccessibilityNodeInfo): Placement? {
        val itemNode = itemNodeOf(node) ?: return null
        val info = try {
            itemNode.collectionItemInfo
        } catch (t: Throwable) {
            null
        } ?: return null
        val collection = collectionAbove(itemNode) ?: return null
        val rows = collection.rowCount
        if (rows > 1 && info.rowIndex >= 0) return Placement(info.rowIndex + 1, rows, false)
        val columns = collection.columnCount
        if (columns > 1 && info.columnIndex >= 0) return Placement(info.columnIndex + 1, columns, true)
        return null
    }

    /** "3 of 12", from the collection the node belongs to. Nothing when the count is unknown. */
    private fun positionOf(node: AccessibilityNodeInfo): String? {
        val placement = placementOf(node) ?: return null
        return getString(R.string.reader_position, placement.index, placement.count)
    }

    /**
     * The raw signal for the log, so one export says why a position is missing instead of a theory:
     * "-" no item at all, "item/nocoll" an item with no container count, "item/count1" a container
     * that reports one row, "3/14" a working position, with a trailing c when it is a column.
     */
    private fun positionTokenOf(node: AccessibilityNodeInfo): String {
        val itemNode = itemNodeOf(node) ?: return "-"
        val info = try {
            itemNode.collectionItemInfo
        } catch (t: Throwable) {
            null
        } ?: return "item/noinfo"
        val collection = collectionAbove(itemNode) ?: return "item/nocoll"
        val rows = collection.rowCount
        if (rows > 1 && info.rowIndex >= 0) return (info.rowIndex + 1).toString() + "/" + rows
        val columns = collection.columnCount
        if (columns > 1 && info.columnIndex >= 0) {
            return (info.columnIndex + 1).toString() + "/" + columns + "c"
        }
        return "item/count1"
    }

    /**
     * Expanded or collapsed, from the action the node offers: a node that offers to expand is
     * collapsed, one that offers to collapse is expanded. Android has no state flag for this.
     */
    private fun expandStateOf(node: AccessibilityNodeInfo): String? {
        var collapsed = false
        var expanded = false
        try {
            for (action in node.actionList) {
                when (action.id) {
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND.id -> collapsed = true
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE.id -> expanded = true
                }
            }
        } catch (t: Throwable) {
            return null
        }
        return when {
            expanded -> getString(R.string.reader_state_expanded)
            collapsed -> getString(R.string.reader_state_collapsed)
            else -> null
        }
    }

    /**
     * What the app calls this element, when it says anything. Android has no role-description field
     * on a node, so this reads the extras the app or the web engine may have filled in, and stays
     * silent when they are empty.
     */
    private fun roleFromExtras(node: AccessibilityNodeInfo): String {
        val extras = try {
            node.extras
        } catch (t: Throwable) {
            null
        } ?: return ""
        for (key in extras.keySet()) {
            if (!key.contains("role", true)) continue
            val value = try {
                extras.get(key)?.toString().orEmpty()
            } catch (t: Throwable) {
                ""
            }
            if (value.isNotBlank()) return value
        }
        return ""
    }

    /** The actions a node says it supports. A refusal is predictable from this list. */
    private fun declaresScrollAction(node: AccessibilityNodeInfo): Boolean = try {
        node.actionList.any { action ->
            val id = action.id
            id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id ||
                id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id ||
                id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id ||
                id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id ||
                id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id ||
                id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id ||
                id == AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_LEFT.id ||
                id == AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_RIGHT.id ||
                id == AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_UP.id ||
                id == AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_DOWN.id
        }
    } catch (t: Throwable) {
        false
    }

    /** Where a node sits on the screen, for the per-stop log line. */
    private fun boundsOf(node: AccessibilityNodeInfo): String = try {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        rect.left.toString() + "," + rect.top + "," + rect.right + "," + rect.bottom
    } catch (t: Throwable) {
        "?"
    }

    private fun flagOf(node: AccessibilityNodeInfo, read: (AccessibilityNodeInfo) -> Boolean): Boolean =
        try {
            read(node)
        } catch (t: Throwable) {
            false
        }

    /** Class, window and package in one token, so a refused action names the window it refused from. */
    private fun describeNodeForLog(node: AccessibilityNodeInfo): String {
        val name = classNameOf(node)
        val window = nodeWindowId(node)
        val pkg = try {
            node.packageName?.toString().orEmpty()
        } catch (t: Throwable) {
            ""
        }
        return name + "#" + window + (if (pkg.isNotEmpty()) "@" + pkg else "")
    }

    /** A launcher calls its page container a workspace, a pager or a carousel, never a list. */
    private fun looksLikePager(node: AccessibilityNodeInfo): Boolean {
        val name = try {
            node.className?.toString().orEmpty()
        } catch (t: Throwable) {
            ""
        }
        return name.contains("Pager", true) ||
            name.contains("Workspace", true) ||
            name.contains("Carousel", true) ||
            name.contains("HorizontalScroll", true)
    }

    private fun nodeWindowId(node: AccessibilityNodeInfo): Int = try {
        node.windowId
    } catch (t: Throwable) {
        -1
    }

    /** The first descendant, two levels down, that declares a scroll action. */
    private fun firstScrollableChild(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        for (index in 0 until minOf(node.childCount, MAX_SCROLL_CHILDREN)) {
            val child = try {
                node.getChild(index)
            } catch (t: Throwable) {
                null
            } ?: continue
            val declares = try {
                child.isScrollable || looksLikePager(child) || child.actionList.any { action ->
                    val id = action.id
                    id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id ||
                        id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id ||
                        id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id ||
                        id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id ||
                        id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id ||
                        id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id ||
                        id == AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_LEFT.id ||
                        id == AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_RIGHT.id ||
                        id == AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_UP.id ||
                        id == AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_DOWN.id
                }
            } catch (t: Throwable) {
                false
            }
            if (declares) return child
        }
        return null
    }

    private fun classNameOf(node: AccessibilityNodeInfo): String =
        node.className?.toString()?.substringAfterLast('.') ?: "none"

    private fun sourceOf(event: AccessibilityEvent): AccessibilityNodeInfo? = try {
        event.source
    } catch (t: Throwable) {
        null
    }

    private fun firstNonBlank(vararg values: String?): String? {
        for (value in values) {
            if (!value.isNullOrBlank()) {
                return value.trim()
            }
        }
        return null
    }

    /** One announcement should be one thing: anything longer is cut at a word boundary. */
    private fun limit(text: String, max: Int = MAX_ANNOUNCEMENT): String {
        if (text.length <= max) {
            return text
        }
        val cut = text.substring(0, max)
        val space = cut.lastIndexOf(' ')
        return if (space > 0) cut.substring(0, space) else cut
    }

    private fun isRepeat(text: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        val repeat = text == lastText && now - lastAt < REPEAT_WINDOW_MS
        lastText = text
        lastAt = now
        return repeat
    }

    /** What Android says is enabled right now, so a report can show who else is running. */
    private fun logEnabledServices() {
        val manager = getSystemService(AccessibilityManager::class.java) ?: return
        val list = try {
            manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .joinToString("; ") { info ->
                    val service = info.resolveInfo?.serviceInfo
                    (service?.packageName ?: "?") + " feedback=" + info.feedbackType
                }
        } catch (t: Throwable) {
            "failed: " + t
        }
        Log.i(TAG, "enabled services: " + list)
    }

    private fun eventName(type: Int): String = when (type) {
        AccessibilityEvent.TYPE_VIEW_FOCUSED -> "focused"
        AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED -> "accessibilityFocused"
        AccessibilityEvent.TYPE_VIEW_HOVER_ENTER -> "hoverEnter"
        AccessibilityEvent.TYPE_VIEW_HOVER_EXIT -> "hoverExit"
        AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> "textChanged"
        AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> "windowStateChanged"
        else -> type.toString()
    }

    /**
     * Android interrupts us when something else takes the audio, an incoming call for instance.
     * Speech must stop through NVDA's own cancel path, so its queue and the sink agree afterwards,
     * and the Android engine must stop too because both can be talking.
     */
    override fun onInterrupt() {
        DiagnosticLog.add("reader interrupted, cancelling speech")
        try {
            speech?.stop()
        } catch (t: Throwable) {
            Log.w(TAG, "stop failed", t)
        }
        navHandler?.post {
            try {
                Python.getInstance().getModule("reader").callAttr("cancel_speech")
            } catch (t: Throwable) {
                Log.e(TAG, "cancel_speech failed", t)
            }
        }
    }

    /**
     * Android unbinds the service both when the user switches the reader off and when the system
     * recycles it. The exit earcon belongs to the first case only.
     */
    override fun onUnbind(intent: Intent?): Boolean {
        val enabled = isReaderEnabled()
        DiagnosticLog.add(
            "unbind: reader " + (if (enabled) "still enabled, so no exit sound" else "switched off")
        )
        if (!enabled) playExitSound("unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (!isReaderEnabled()) playExitSound("destroyed")
        stopProximityWatch()
        eventQueue?.shutdown()
        eventQueue = null
        stopNavigationThread()
        // ReaderBridge holds this service: leaving it set would run commands against a dead one.
        ReaderBridge.detach(this)
        SpeechBridge.detach()
        speech?.shutdown()
        speech = null
        super.onDestroy()
    }

    private companion object {
        // Same tag as SpeechController so both kinds of line reach the same log report.
        const val TAG = "NVPocket"

        /** When the start earcon last played, so a system rebind does not replay it. */
        @Volatile
        var lastStartSoundAt = 0L

        const val NAV_THREAD_NAME = "nvpocket-nav"
        const val SAY_ALL_THREAD_NAME = "nvda-say-all"
        const val TYPING_DEDUPE_MS = 700L
        const val CLIP_LABEL = "NVPocket"

        const val MAX_ANNOUNCEMENT = 200
        const val MAX_DIALOG_CHARS = 400
        const val MAX_TYPING_ECHO = 200
        const val BACKSPACE = "\b"
        const val MAX_SEARCH_DEPTH = 40
        const val MAX_DIALOG_DEPTH = 3
        const val MAX_NODES = 800
        const val MAX_CLIMB = 6
        const val REPEAT_WINDOW_MS = 300L
        const val SCROLL_SETTLE_MS = 150L
        /** How far a sent swipe travels, as a fraction of the screen width. */
        const val SWIPE_REACH = 0.75f
        /** Where the swipe starts vertically, as a fraction of screen height. */
        const val SWIPE_CENTRE_Y = 0.55f
        const val SWIPE_MS = 380L

        /** How long the user's own gesture is given to leave the touch pipeline first. */
        const val SWIPE_DELAY_MS = 200L
        const val MAX_SCROLL_CANDIDATES = 6

        /** How long a new window is given to lay out before its first element is focused. */
        const val FOCUS_NEW_WINDOW_MS = 400L
        const val MAX_FOCUS_SEARCH_DEPTH = 12

        /** How far down a row is searched for the switch it owns. */
        const val MAX_STATE_SEARCH_DEPTH = 3

        /** Two labelled children, or this many, make a node a wrapper rather than an element. */
        const val MAX_AGGREGATE_CHILDREN = 3
        const val MAX_AGGREGATE_DEPTH = 3
        const val MAX_CONTAINER_LOG_CHILDREN = 3
        const val MAX_TRACKED_WINDOWS = 64

        /** How long the same role is treated as one landing rather than two. */
        const val SOUND_REPEAT_MS = 250L

        /** How far up a list item is searched for the collection that holds its count. */
        const val MAX_COLLECTION_ANCESTOR_DEPTH = 4

        /** How deep and how wide the search for a stop's words goes when it has none of its own. */
        const val MAX_LABEL_DEPTH = 6
        const val MAX_LABEL_NODES = 200

        /** How many candidates one scroll may try, so a report stays readable. */
        const val MAX_SCROLL_ATTEMPTS = 4
        const val MAX_SCROLL_CHILDREN = 12
        /** How long a boot may take before the reader says it is starting. */
        const val SLOW_BOOT_MS = 1500L

        /** Two starts closer together than this are the same start, not two. */
        const val SOUND_DEBOUNCE_MS = 2000L
        const val CUE_VIBRATE_MS = 60L
        const val MAX_SCROLL_SEARCH_DEPTH = 12
        /** How long after a swipe its own touch events are still ignored. */
        const val SWIPE_GUARD_MS = 400L
        const val STATUS_BAR_DIVISOR = 8

        // What a gesture says when it has nothing to report. The text lives in resources, so
        // it follows the phone's language instead of being fixed Arabic.
        val HANDLED_TYPES = intArrayOf(
            AccessibilityEvent.TYPE_VIEW_HOVER_ENTER,
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        )
    }
}
