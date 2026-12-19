NVPocket — a port of NVDA to Android (unfinished)
====================================================
(Arabic version: README.ar.md)

NVPocket is built on NVDA, the open source screen reader from NV Access, and it is an independent
project: it is not made by NV Access, not endorsed by them, and not supported by them. NVDA is used
here under the GNU General Public License version 2, and all of NVDA's notices are kept in LICENCES.

Install it on your phone: see "Install on your phone" below.
Build it yourself: see BUILDING.md.
What changed in each release: see CHANGELOG.md.

What this is, in two lines: a screen reader for Android, built by putting NVDA 2026.3.2 inside an
embedded Python and replacing everything Windows-specific with an Android equivalent. It works and
it is usable, and it is not finished.

Status you must know before you install or build it
---------------------------------------------------
- This is an unfinished port. What is here is what one person was able to port.
- It has only ever been built and run on one phone, a Realme RMX3785 on Android 15 (API 35). Nobody
  has built it anywhere else. The first build on your machine may need small fixes in the native
  library paths and the Gradle settings, and that is expected, not your mistake.
- Nobody is maintaining it. No one is obliged to answer an issue, fix a bug or accept a change.

Install on your phone
---------------------
You need a 64-bit ARM phone running Android 8.0 (API 26) or newer. That is every mainstream phone
made since about 2018; a 32-bit-only phone cannot run it. It is not in the Play Store: it is
installed from a file.

1. Download the APK from the Releases page of this repository, and take the newest release.
2. Open the downloaded file. The first time, Android asks whether your browser or file manager may
   install unknown apps: allow it, then continue the install.
3. Open NVPocket once it is installed. It asks to be switched on: go to Settings, Accessibility,
   NVPocket, and switch it on. Android then shows a dialog about the app reading the screen. That
   permission is the whole job of a screen reader, and without it the app does nothing.
4. If TalkBack is already on, switch it off first. Two screen readers running at once fight each
   other.

Every APK in Releases is signed with the same key, and that key's certificate has this SHA-256
fingerprint:

```
102FD182C8EDD006406B2DD793C118037E5B86A1DA4D30F07ABD88D5D11CF317
```

Each release note gives the SHA-256 of the APK file itself, so you can check that a download arrived
whole. It is a debug key, which is what a self-built port can use; it is not a company key and not a
Play Store key.

How to build it
---------------
BUILDING.md has the full steps, written for Windows. Nothing in the project is Windows-specific
except the commands written in that file: on Linux or macOS the same Gradle tasks work, with
`./gradlew` instead of `gradlew.bat`, and Android Studio on either platform builds it.

Open the project in Android Studio, or run:

```
gradlew.bat :app:assembleDebug
```

Toolchain it was written against: AGP 9.3.1, Gradle 9.6.1, Kotlin 2.3.21, Chaquopy 17.2.0 with
Python 3.13, compileSdk 36, minSdk 26, and the arm64-v8a architecture only. No NDK and no CMake are
needed: the eSpeak NG library is already in app/src/main/jniLibs/arm64-v8a and its data is already
in app/src/main/assets/espeak-ng-data.
There is no signing key here. A release build needs your own; without a release.properties file the
build is a debug build.

What works today
----------------
- A complete touch screen reader: touch exploration, focus that follows the finger, and gestures it
  does not use are passed through to the system instead of being swallowed.
- 59 commands, every one of them assignable to any of the 48 gestures the port recognises.
- Continuous reading with a real stop, caret and selection announcements, and a review cursor with
  three modes.
- Five reading and reporting commands: current focus, clipboard, copy last spoken, current line,
  current selection.
- The add-on manager and the add-on store: install, update, disable, enable, remove, and an
  add-on's own item appearing in the NVDA menu's Tools submenu.
- NVDA's settings window with its 21 categories in NVDA's order, with the Speech and Keyboard
  panels working and the rest listed honestly.
- A log file inside the app's private storage, and an explicit "Export log" item that copies it to
  the Download folder when the user asks for it.

What does not work, and is not here
-----------------------------------
- Braille. There is no display transport and no braille output path.
- Browse mode and web navigation.
- Document formatting and document navigation.
- Reporting the formatting of the focused element: headings, links and lists are not announced, and
  links in particular cannot be detected reliably from Android's accessibility API.
- Add-ons whose work depends on Windows interfaces: they install and appear, and the part that needs
  a Windows interface does nothing. A synthesizer add-on cannot work at all: Windows synthesizers
  need a DLL loaded through NVDA's Windows helper, most open Windows dialogs, some use COM, and none
  of that exists here.
- Only two voices exist: the bundled eSpeak NG, and the phone's own text-to-speech engine.
- Object presentation, configuration profiles, remote access, math, the magnifier and input help.
- In the settings window, every category that says "Not ported yet" is exactly one of the unported
  ones above. Nothing there is a fake control.
- On Android 13 and older, TalkBack's back-and-forth two-direction gestures cannot be recognised,
  because Android only gives an app the raw touch stream from Android 14 onwards.

Why there is also an Arabic interface
-------------------------------------
The source this port started from was written by Ali Abdel Wahab, an Arabic-speaking developer,
and came with an Arabic interface. It was kept, and it was extended to cover the screens this
port added, so the whole reader can be used in Arabic: the settings window, the NVDA menu and
every message. README.ar.md is the Arabic version of this file. The English interface is
complete as well, and it is what a phone whose language is not Arabic shows.

Licences
--------
- The code taken from NVDA is under the GNU GPL version 2, with NV Access and its authors credited.
- The eSpeak NG engine and its data are under the GNU GPL version 3, from nvaccess/espeak-ng at
  commit 3fa99a2dae33a7c61265d411c11eaf109ae69676, dated 2026-10-28, which is the exact version of
  both the library and the data bundled here. Upstream: https://github.com/nvaccess/espeak-ng
- The Kotlin application and the compatibility layer are under the same GPL v2 terms.
- Full texts and the notice are in LICENCES/: GPL-2.0.txt is the plain GPL v2 text, NVDA-license.txt
  is NVDA's own licence file (the same licence with two additional exceptions), and GPL-3.0.txt,
  COPYING.APACHE.txt and NOTICE.txt cover the rest. Redistribution and modification stay under the
  same licences.

Credits
-------

NVPocket started from someone else's work, and this is where that is named.

Ali Abdel Wahab wrote the base source this project began from: the port of NVDA to Android,
including the accessibility service, the audio output and the add-on manager.

NV Access and the NVDA contributors wrote NVDA itself.

NV Access and the eSpeak NG contributors wrote the speech engine bundled here.

Ali's community for modern screen-reading programs is at https://t.me/yuiopasr, for people
interested in modern screen readers.

If you continue this work
-------------------------
Take it, change it, publish it. Keep the licences and the notice with it, and say plainly what is
finished and what is not, because the next blind user deserves to know before installing it.
