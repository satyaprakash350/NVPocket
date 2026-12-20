# Changelog - NVPocket

Every entry describes one release. Version numbers and build numbers come from
`app/build.gradle.kts`.

## 2.19 - versionCode 31

- A two-finger swipe now goes to the app it was made on. The service asks Android for two-finger
  passthrough (`flagRequest2FingerPassthrough`) alongside the multi-finger gestures it already
  asked for, so the system delivers a two-finger swipe to the app as a one-finger drag instead of
  keeping it for the reader. This is what TalkBack does, and it is what opens a launcher's app
  list and drops the notification shade; the reader's own swipe injection is gone, along with the
  hand-back rule that only ever existed to decide whether to inject one.
- Consequences, stated plainly: two-finger up, down, left and right no longer run the reader's
  scroll commands, so the scroll announcement and the scroll tone are gone for those four
  gestures; the app scrolls itself and turns its own pages. Two-finger taps and double taps are
  unaffected, because only swipes pass through.
- Navigation tones follow the mapping the user supplied from his jieshuo configuration, sourced
  only from the default pack of the Navigation Sounds add-on: the quiet tick is now clock.wav, and
  the first-item and last-item blips are progressbar.wav. Everything else keeps the file it had.
  The two list enter and leave tones are still generated here, because that pack has no file for
  them.
- Nothing else changed: the one-finger gesture path, NEXT and PREVIOUS, the stops, their order and
  the anchor are exactly as v2.18 left them.

## 2.18 - versionCode 30

- The swipe layer is back to what 2.11 shipped: the stop list and its order, the anchor, the
  nearest-stop resolution, the duplicate guard, the scroll hand-back, "End of screen" and the
  scroll-at-the-end path are 2.11's code again, unchanged. Everything 2.12 to 2.17 added to those
  is out.
- Kept, because none of it touches swiping: the proximity sensor off by default, the version and
  version code on the first log line, the per-utterance and callback speech logging, and the
  twenty-second heartbeat.

## 2.17 - versionCode 29

- Every utterance is now in the log, on the side that submits it: `SPEECH utter id=... chars=N
  queue=flush volume=0.85 result=0 synth=<engine>/<voice> pending=N speaking=false audio acc=7/15
  music=11/15 ringer=2 musicActive=true`. The audio field is the one that tells a reader talking
  into a stream at zero apart from a reader that submits nothing.
- Every callback is in the log too: `SPEECH start`, `SPEECH done`, `SPEECH stopped interrupted=...`,
  and the existing error line with its code. A phrase that is deferred because the engine is not
  ready says so, with the queue depth; a phrase dropped by the dedup guard says so; a stop says how
  many queued and outstanding phrases it threw away. If the reader is silent, the log now says
  which side of the handoff went quiet.
- Scrolling at the end of a list: when the walk up from the anchored row finds no scrollable
  within six levels, the tree is asked for every scrollable on the screen and the one that holds
  the row is moved. Every "no stop beyond" line in the last log said scroller=false, including
  inside Settings, which is why the end of a list was a wall. The log now says which way the
  scroller was found: `via=climb`, `via=tree`, or `-`.
- Nothing else changed: the v2.16 re-arm, the proximity default, the stop order, the earcons, the
  positions, the volume keys and the hand-back are as they were.

## 2.16 - versionCode 28

- The proximity sensor is out of behaviour. It is off by default, so nothing on the default path
  reads it: the behaviour and its setting stay in the code, dormant, because it was asked for once
  and then reversed. The reading on the test phone said "covered" whenever a finger touched the
  screen below the earpiece, which silenced the reader in ordinary use.
- Touch exploration is asked for again on every change of the window in front of the user, which
  is what happens when the NVDA menu opens and when it closes, and again after a single quiet
  heartbeat. Both logs show gesture delivery dying after the menu opened while the service still
  reported touch exploration as on, so the flag alone is not evidence that gestures are arriving.
- A swipe no longer re-anchors on a finger landing: that rule was being fed by accessibility focus
  events rather than by real touches, which is the thing it was meant to be different from.
- A NEXT at the end of a screen says "End of screen" and leaves the anchor alone. It used to do
  nothing and say nothing, and because the anchor stayed on the last stop, the swipe after it did
  nothing either.
- The stop line carries `src=own|child|deep`, which says where the spoken label came from, so a row
  that reads as a container with `own=0` can be told apart from one whose label was found deeper.
- Nothing else changed: the v2.14 stop order, the earcons, the positions, the volume keys and the
  hand-back are as they were.

## 2.15 - versionCode 27

- The log says which build wrote it: the first line is now `---- app started <date> version 2.15
  code 27 ----`. A log that does not name its APK cannot be matched to a report.
- A heartbeat every twenty seconds: `heartbeat: gestures=N touches=N events=N flags=0x...
  touchExploration=true filteringKeys=true`, and a `touch: finger down, pipeline alive` line on every
  first finger down. When two beats in a row bring window events but no gesture and no touch at
  all, touch exploration is asked for again and the log says `touch: re-armed touch exploration`.
  A dead gesture pipeline is now visible instead of silent.
- The swipe anchor moves only when a swipe moves it, or when a finger lands. An app moves
  accessibility focus on its own when a list scrolls or a chat arrives, and the anchor used to
  follow it: NEXT went from 15 to 24 of 28 and PREVIOUS then walked the bottom bar backwards.
- The proximity sensor no longer mutes on a flicker. A reading has to stand for 300 ms before it is
  acted on, because the sensor on the test phone flipped several times a second and every flip
  dropped what the reader was saying: 33 utterances in one session.
- A row whose words live in a child reads as that child, then its role and its position, instead of
  every child joined into one lump: a WhatsApp row was 188 characters of name, message and time
  with no place in the list. The full text of the focused element is still available through the
  read-current-line command.
- Nothing else changed: the v2.14 stop order, the v2.12 hand-back, the dedup guard, the earcons,
  the volume keys and the positions are as they were.

## 2.14 - versionCode 26

- A row inside a scrolling list is now a stop in the swipe order. The collector treated a
  scrolling container as a control that owns what is inside it, so its rows were left out of the
  list: in WhatsApp every chat row reached the user only through a focus event, the toolbar and the
  tabs carried `at=12/16` while every row carried none, and NEXT from a row fell out of the app.
  A scrolling container, or a node that publishes how many items it holds, no longer hides its
  children, so the rows enter the list in screen order at the moment of the swipe. The rule that
  stops a switch inside a settings row from becoming a second stop is untouched.
- The system bars are walked last instead of first. Android returned the windows with the
  navigation bar ahead of the app, which is why the bar was stop 1 of 16 and why NEXT from a chat
  row landed on the system buttons. The active window's stops now come first, other windows next,
  and the status and navigation bars last.
- When the focused node is not in the freshly built list, which is the normal case for a row that
  arrived through a focus event, NEXT and PREVIOUS now pick the nearest stop above or below it by
  screen position instead of jumping to the first or last item.
- One new log line per swipe, `items: N stops, current=i/N first=... last=...`, so a report shows
  whether a row was in the list and where the walk started.
- Nothing else changed: the v2.12 hand-back, the positions, the earcons, the rescue, the dedup
  guard, the volume keys and the proximity sensor are as they were in 2.13.

## 2.13 - versionCode 25

- A stop that arrives twice no longer becomes two stops. One landing on the screen can reach the
  reader as two events, a touch and the focus it causes, or a focus and a content change, and each
  of them used to announce the node again: the log showed 29 pairs of the same node, the same words
  and the same spoken length, 25 to 176 ms apart, in WhatsApp, in Settings, in the launcher and in
  this app itself. The second one is now dropped: no words, no tone, and a `dup dropped:` line in
  the log so the count is visible.
- The guard is the same node, in the same place on the screen, with the same words, inside 400 ms.
  Text alone would swallow a real return to the same item, and node alone would swallow a row whose
  words changed, so it is keyed on all three. A deliberate move back to an item is far slower than
  the window and still speaks.
- Nothing else changed: the scroll hand-back, the logging, the volume keys, the proximity sensor
  and the navigation sounds are exactly as they were in 2.12.

## 2.12 - versionCode 24

- Two-finger swipe up and swipe down work again on the home screen and for the notification
  shade. The hand-back rule used to ask whether any node declared a scroll action, and a launcher
  keeps a scroll view that declares them and refuses every one: so the gesture was taken, every
  action came back false, a swipe was injected instead, and Android cancelled it. The rule now asks
  whether a scroll action actually moved the content. If one does, the gesture is consumed and the
  content is scrolled; if every declared action refuses, the gesture is handed back to Android, so
  the launcher opens its app list and the shade comes down as they should. The trial is bounded by
  a deadline so the gesture callback still returns promptly.
- The horizontal two-finger swipe still turns a page: it is never handed back, because nothing in
  Android uses it and a home screen needs it.
- Nothing else changed: the logging, the volume keys, the proximity sensor and the navigation
  sounds are exactly as they were in 2.11.

## 2.11 - versionCode 23

- The volume keys now change the reader's own audio while a finger is on the screen. Speech and
  the navigation tones both play on the accessibility stream, so the keys move that stream and the
  media volume is left alone; with the finger up the keys do what they always did. The new level is
  spoken as a percentage, because a blind user cannot read a volume panel he is not touching. The
  accessibility service now asks to filter key events, which is what lets it take the keys at all.
- Covering the proximity sensor stops speech at once and keeps it stopped until the phone is
  uncovered. The sensor is registered while the reader runs and released when it stops, on the
  normal delay, with no wake lock.
- Both behaviours are on by default and each has its own stored setting in
  `AndroidPrefs` (volume keys with a finger down, proximity silence), ready for the Android
  category in the NVDA settings tree. There is no visible switch yet.
- The log now answers "did that stop really speak?" on its own. Every stop that reaches speech
  writes one `stop:` line, whether it arrived by touch, by a swipe or by the screen taking focus
  itself; before this, only swipes wrote one, and one landing could write two. `len` is the length
  of the text actually sent to the speech engine after the rescue that finds words in a child
  node, the new `own` field is the length of the node's own label, and `earcon` names the
  navigation tone that played for that stop, or `off` when navigation sounds are switched off and
  `-` when the tone was skipped because the role had not changed. The words themselves are still
  never written, only how many characters there were.
- Speech: the -5 repeat now writes `SPEECH retry reached the audio output` when the repeated
  phrase starts and `SPEECH retry finished` when it ends, so one log shows whether the retry
  actually worked instead of only that it was attempted. A phrase dropped because the sensor is
  covered is logged too, so silence in the log is never a mystery.
- Positions are unchanged: tabs, carousels and anything that publishes its own collection still
  report where they sit. Nothing now treats an app that publishes no item counts as broken, since
  other Android screen readers do not report those either.
- Nothing else changed: the slider handling, the silence rules and the navigation sounds are
  exactly as they were in 2.9.

## 2.9 - versionCode 21

- Navigation sounds. A short tone says what kind of element a finger or a swipe has landed on: a
  button, a link, a heading, an edit field, a tab, a slider, a progress bar, an image, a check box,
  a radio button or a switch. A quiet tick means the element is the same kind as the one before it,
  a low blip marks the first item on a screen and a high one the last, and entering or leaving a
  list is a rising or a falling pair.
- The tones: eleven of them, one per role, are the default sound pack of the Navigation Sounds
  NVDA add-on, taken unmodified from commit fb7b3b2 of https://github.com/ahmedthebest31/navsounds
  and used under that project's GPL v2, with the commit recorded in `LICENCES/NOTICE.txt`. The other
  five - the quiet tick, the first and last blips, and the rising and falling list pairs - do not
  exist there and are generated for this port by `tools/make-earcons.py`. Nothing from that
  project's TalkBack, voiceover, jieshuoSounds, kf or typing packs is used. The whole set is 175 KB.
  They play through a SoundPool on the accessibility audio usage, so a tone never interrupts speech
  and speech never interrupts a tone.
- A Navigation sounds screen, under Preferences and also reachable from the Speech panel: one
  switch, on by default, and the volume follows the speech volume so there is one volume to set.
- Speech: an output failure, which is Android error -5, now repeats the same phrase once after a
  short delay instead of rebuilding the speech engine. Before this, the phrase that failed was
  marked finished and never heard.

## 2.8 - versionCode 20

- A stop that has no words of its own is no longer a silent stop. The reader looks one level
  deeper for the words, inside controls it used to step over, and if there are none anywhere it
  skips the stop and lets the children become stops instead. In the Settings app that was three
  stops in a row with nothing in them.
- A slider and a progress bar are stops now. They carry a range rather than a click, so the old
  test for "is this a control" missed them completely and the volume slider could never be reached.
- The position in a list now looks for the item on the node and on its children, and for the count
  on the container above, because a stop is often the clickable row rather than the item itself.
  The log records which of those was found, so a missing position is a fact rather than a theory.
- The per-stop log line also records the child classes of a container it skips.
- The log is one file now. `nvpocket-log.txt` is overwritten at each start and there is no
  `nvpocket-log-previous.txt` beside it, so there is only ever one log to send.

## 2.7 - versionCode 19

- Every stop now says what it is, after its name. A heading says heading, a link says link, a tab
  says tab and whether it is the one showing, a row in a list says where it sits as "3 of 12", a
  slider and a progress bar say their percentage, an image says image, and a row that offers to
  open or close says collapsed or expanded. Nothing else gained a word, so a screen that was quiet
  before is still quiet.
- The words come from what Android actually publishes: the node's class, its heading flag, its
  collection item and its range. Android has no heading level of its own, so a heading says its
  level only when the app publishes one, and the plain word otherwise.
- The per-stop log line now carries the role, the heading level, the position in the list, the
  percentage and whatever role the app itself names, so a whole screen can be checked from a
  report without listening to every stop.

## 2.6 - versionCode 18

- The old working name is gone from everything a user or a developer can see. The log file the app
  writes is `nvpocket-log.txt`, in the folder `NVPocket` (inside the app's private storage, and in
  Downloads after an export). A saved diagnostic report is named `nvpocket-report-<date>.txt`. A
  log or report exported before this release keeps the name it was saved with.
- The add-on store identifies itself to NV Access as the NVPocket Android port, so nothing reaches
  NVDA's add-on server under a name that is not this project's.
- The project builds under the name NVPocket: `rootProject.name` is NVPocket, and the Python entry
  point says so in its first line.
- Nothing in the repository advertises the on-device tooling it was first built with: the two
  no-op log sender entries are out of the manifest, and the pasted build error and a stale comment
  are out of the Gradle file. The Android-side code comment now says plainly that the Android layer
  was written for this port, which is what the notice says too.
- The licence paperwork is easier to check. `LICENCES/NOTICE.txt` no longer talks about a source
  handover: it names the upstream eSpeak NG commit the bundled speech library and data were built
  from, which is the corresponding source the GPL v3 asks for. `LICENCES/GPL-2.0.txt` is now the
  plain GPL v2 text, and NVDA's own licence file, which carries two additional exceptions, is kept
  beside it as `LICENCES/NVDA-license.txt`. `LICENSE` now carries the copyright line of the port.
- README.md has install steps for a phone, the signing certificate fingerprint so a download can be
  checked, the real command count (59 commands over 48 gestures), and the Arabic interface
  explained. BUILDING.md says plainly that your own debug key is fine unless you are replacing an
  install of the published APK.

## 2.5 - versionCode 17

- The app is now called NVPocket and its application id is `io.sp.nvpocket`. The Kotlin package,
  the Gradle namespace, the manifest, the accessibility service, the Python references to the Kotlin
  bridges, the spoken strings in both languages and the documents all follow the new name. Because
  the application id changed, this installs as a new app rather than replacing an earlier build.
- The README says plainly that NVPocket is built on NVDA and is an independent project, not made,
  endorsed or supported by NV Access.
- A top-level `LICENSE` file carries the plain GNU GPL v2 text, and `LICENCES/NOTICE.txt` now records
  where the Arabic interface strings come from: NVDA's own Arabic translation under GPL v2, and
  TalkBack's Arabic gesture and action names under Apache 2.0.

## 2.4 - versionCode 16

- Two-finger vertical swipes on a home screen are now handed back to Android when no node on the
  screen declares a scroll action. The launcher refuses every scroll action it is offered, and the
  injected swipe was being cancelled before the launcher's own gesture handler saw it, so the app
  list never opened. Handing the gesture back lets the launcher open it itself, and the same rule
  covers two-finger swipe down for the notification shade.
- One log line per stop on the swipe walk: class, window, package, role, label length, bounds and
  the clickable and focusable flags. Never the text itself, so the log still holds no screen
  content.

## 2.3 - versionCode 15

- A new screen no longer announces itself as one lump. The test for "is this a real element"
  accepted any view that was focusable or had any action, which is nearly every view, so the window
  root was chosen every time and the reader read the whole screen as one block. A node now has to
  carry words of its own or be genuinely actionable, and containers are stepped over.
- The swipe walk refuses the same kind of node: a non-actionable container whose words are only the
  words of the children inside it is no longer a stop.

## 2.2 - never released, superseded by 2.3

- First attempt at tightening the new-screen focus. Never released.

## 2.1 - versionCode 13

- Stops within a window are ordered by where they sit on the screen, top to bottom then left to
  right, instead of the app's internal tree order. The back arrow of a settings page now comes
  before its content rather than after it. Windows keep their own order, so a dialog stays put.

## 2.0 - versionCode 12

- A control inside another control is one stop, not two. A clickable settings row and the switch
  inside it used to be announced separately; the row wins and now carries the switch's role and its
  on or off, so no information is lost.
- A labelled node is skipped when the stop before it is its own parent carrying the same words,
  which was the same paragraph being read twice.

## 1.9 - versionCode 11

- Swipe directions corrected. Android reports a finger travelling right, which the port mapped onto
  TalkBack's gesture named "left" because TalkBack names a gesture by the direction the content
  moves. That gesture defaulted to previous, so a right swipe went backwards. Right is now next and
  left is previous, for one finger, three finger settings and four finger containers. The
  two-finger page turn is unchanged, because there the finger moves the content and left is
  forward. Only defaults changed; any assignment made in the gesture settings is kept.
- A newly opened window puts accessibility focus on its first real element instead of leaving it to
  Android, which was choosing the bottom navigation bar.

## 1.8 - versionCode 10

- The decision to hand a vertical two-finger swipe back to Android now uses the same search the
  scroll itself uses. It used to look only at the focused row's immediate parents, so a list could
  be declared unscrollable seconds after it had scrolled, and the gesture was handed back at
  random.
- Home screen page turning: a launcher is a pager, not a scroller, and refuses the four scroll
  actions. The page actions (`ACTION_PAGE_LEFT` and `ACTION_PAGE_RIGHT`, 16908360 and 16908361) are
  now tried as well, and a node that declares one counts as scrollable.

## 1.7 - versionCode 9

- One log line per candidate and action on a scroll: class, window id, package, action id and the
  boolean that came back, so a refusal names itself.
- Each candidate is refreshed before the action is sent, the active window's nodes are tried first,
  and the candidate's own children are tried when it refuses, because the thing that really scrolls
  is often a child of the thing that looks scrollable.

## 1.6 - versionCode 8

- Boot from 6.2 s to 1.6 s. The synthesizer is built once instead of twice (NVDA's
  `speech.initialize()` already sets the configured synthesizer, so the explicit `setSynth` before
  it was thrown away and rebuilt), and the driver no longer probes the engine for a "best voice" on
  a first run, which cost two seconds of engine binding at every start.
- Scroll search reports what it saw: number of windows, roots, the active window, the focused
  class, and the candidate count with their classes.

## 1.5.1 - versionCode 7

- The Python boot clock resets on every boot. A service switched off and on again boots a second
  time inside the same process, and the second boot would otherwise report the time since the first
  one.
- Each boot opens with "reader start() called" in the log, so two boots in one file are easy to
  tell apart.

## 1.5 - versionCode 6

- Boot from 33.6 s to 6.2 s. The Android speech driver built its voice list by asking every
  installed engine for its voices, two seconds each, and NVDA builds that list twice per boot. With
  eight engines installed that was 32 seconds. The driver now asks only the current engine during a
  boot and caches the answer; the full list is built on demand in the speech settings.
- Python's log lines reached the log file for the first time. `DiagnosticLog.add` was a Kotlin
  object method without `@JvmStatic`, so every call from Python raised and was swallowed: no boot
  marks, no synthesizer results, no add-on lines had ever been recorded.

## 1.4 - versionCode 5

- NVDA's own start and exit sounds, taken unmodified from NVDA's source (`source/waves/start.wav`
  and `exit.wav`), played from the Kotlin side before Python exists. The start sound is skipped when
  the service is merely rebound within two seconds, the exit sound plays only when the reader is
  really switched off, and silent or vibrate mode adds a short vibration.
- Contains the 1.3 fixes, which were built but never released.

## 1.3 - never released, superseded by 1.4

- The NVDA menu no longer opens empty: the settings screen treated the menu's own top row as the
  root level and rendered nothing.
- Deeper scroll target search, a slower and longer injected swipe, the two page-turn directions
  corrected, boot marks on both sides, and a short tone plus a "Starting" message while Python
  boots.

## 1.2 - versionCode 3

- Scrolling: the scroll command asked the focused element for the four directional scroll actions,
  which almost no view declares, and the code that would have handed the gesture back to Android
  was never called. It now tries the node, then the action that kind of view declares, then the
  window root, then injects a real swipe; a vertical swipe with nothing scrollable is handed back
  so the notification shade works again.
- The diagnostic report carries the speech state and the boot marks.

## 1.1 - versionCode 2

- Full English interface and the speech engine picker, so any text to speech engine installed on
  the phone can be chosen, Eloquence included.
- Slim build: eSpeak data trimmed to English and Hindi (383 files to 121, 28.9 MB to 1.05 MB) and
  `useLegacyPackaging = true` to compress the native libraries, which took the APK from 46.8 MB to
  20.6 MB.

## 1.0 - versionCode 1

- First build of the forwarded source, with no source changes at all: NVDA 2026.3.2 inside embedded
  Python 3.13, the Kotlin accessibility service, eSpeak NG bundled.
