"""NVDA's settings dialog, in NVDA's order, with NVDA's own strings.

This module is the single description of what the settings window must look like, so the Android
screen can be drawn from NVDA's structure instead of an invented one. Two rules come from the user
and are applied here rather than in the UI code:

* every label is NVDA's own, taken from the translation that ships with this port (nvda.po);
* every category NVDA has appears in NVDA's order, and a category this port has not built says so
  plainly instead of disappearing or apologising.

The category order and the control order inside each panel follow NVDA's own settings dialog as
documented in the user guide (NVDA 2026.3.2), not our convenience.
"""

import json
import traceback

import _diag

from port_strings import _p

# id, the English label NVDA shows (the msgid), and whether this port has the panel.
# The order is NVDA's, from the user guide's settings chapter.
CATEGORIES = [
	("general", "General", False, "Not ported yet: NVDA's general settings (language, save configuration on exit, check for updates)."),
	("speech", "Speech", True, ""),
	("braille", "Braille", False, "Not ported yet: there is no braille output and no braille input in this port."),
	("audio", "Audio", False, "Not ported yet: no ducking of other apps, no audio splitting and no output device choice."),
	("privacy", "Privacy and Security", False, "Not ported yet: no usage statistics and no privacy settings in this port."),
	("vision", "Vision", False, "Not ported yet: no visual highlighting and no screen curtain."),
	("magnifier", "Magnifier", False, "Not ported yet: magnification is not ported to this port."),
	("keyboard", "Keyboard", True, ""),
	("mouse", "Mouse", False, "Not applicable: Android has no mouse."),
	("touch", "Touch Interaction", False, "Not ported yet: NVDA's four touch modes are not ported, and touch here is handled by Android."),
	("review", "Review Cursor", False, "Not ported yet: the review cursor itself is not ported."),
	("object", "Object Presentation", False, "Not ported yet: what NVDA says about roles and states is built in Kotlin here, not in NVDA settings."),
	("input", "Input Composition", False, "Not applicable: specific to typing Asian characters on Windows."),
	("browse", "Browse Mode", False, "Not ported yet: browse mode and web navigation are not ported."),
	("formatting", "Document Formatting", False, "Not ported yet: reporting formatting needs a document model that does not exist here."),
	("navigation", "Document Navigation", False, "Not ported yet: needs a document model that does not exist here."),
	("math", "Math Settings", False, "Not ported yet: reading mathematical content is not ported."),
	("addonStore", "Add-on Store", False, "Not ported yet: the store here reads the stable channel only, with no channel or update notification settings."),
	("remote", "Remote Access", False, "Not ported yet: remote access is not ported."),
	("ocr", "Windows OCR", False, "Not applicable: optical recognition here is specific to Windows."),
	("advanced", "Advanced", False, "Not ported yet: NVDA's advanced settings are for debugging and experiments."),
]

# The Speech panel, in NVDA's control order. Each entry:
# id, kind, the English label NVDA shows, the NVDA config key it drives (or "" when the control is
# a dialog or a list), and whether this port implements it.
SPEECH_CONTROLS = [
	("synth", "button", "Change...", "", True),
	("voice", "combo", "Voice:", "", True),
	("variant", "combo", "Variant:", "variant", True),
	("rate", "slider", "Rate:", "rate", True),
	("rateBoost", "check", "Rate boost:", "rateBoost", True),
	("pitch", "slider", "Pitch:", "pitch", True),
	("volume", "slider", "Volume:", "volume", True),
	("inflection", "slider", "Inflection:", "inflection", True),
	("autoLanguage", "check", "Automatic language switching", "autoLanguageSwitching", True),
	("autoDialect", "check", "Automatic dialect switching", "autoDialectSwitching", True),
	("reportLanguage", "check", "Report language changes", "reportLanguage", True),
	("reportNotSupportedLanguage", "combo", "Report when switching to language is not supported by synthesizer", "reportNotSupportedLanguage", True),
	("symbolLevel", "combo", "Punctuation/symbol level:", "symbolLevel", True),
	("trustVoiceLanguage", "check", "Trust voice's language when processing characters and symbols", "trustVoiceLanguage", False),
	("unicodeNormalization", "combo", "Unicode normalization", "unicodeNormalization", False),
	("sayAllReadingUnit", "combo", "Say all reads by:", "sayAllReadingUnit", False),
	("reportNormalized", "check", "Report \"Normalized\" when navigating by character", "reportNormalizedForCharacterNavigation", False),
	("cldrData", "check", "Include Unicode Consortium data (including emoji) when processing characters and symbols", "symbolDictionaries", True),
	("capPitch", "slider", "Capital pitch change percentage", "capPitchChange", True),
	("sayCap", "check", "Say \"cap\" before capitals", "sayCapForCapitals", True),
	("beepCaps", "check", "Beep for capitals", "beepForCapitals", True),
	("spelling", "check", "Use spelling functionality if supported", "useSpellingFunctionality", True),
	("delayedCharacterDescriptions", "check", "Delayed descriptions for characters on cursor movement", "delayedCharacterDescriptions", True),
	("speechModes", "list", "Modes available in the Cycle speech mode command", "excludedSpeechModes", True),
]

# The Keyboard panel, in NVDA's control order.
KEYBOARD_CONTROLS = [
	("keyboardLayout", "combo", "Keyboard layout", "keyboardLayout", False),
	("echoChars", "combo", "Speak typed characters", "speakTypedCharacters", True),
	("echoWords", "combo", "Speak typed words", "speakTypedWords", True),
	("speakCommandKeys", "check", "Speak command keys", "speakCommandKeys", False),
	("interruptForChars", "check", "Speech interrupt for typed characters", "speechInterruptForCharacters", False),
	("interruptForEnter", "check", "Speech interrupt for Enter key", "speechInterruptForEnter", False),
	("allowSkimReading", "check", "Allow skim reading in Say All", "allowSkimReadingInSayAll", False),
	("beepLowercaseWithCapsLock", "check", "Beep if Typing Lowercase Letters when Caps Lock is On", "beepForLowercaseWithCapslock", False),
	("playSpellingErrors", "check", "Play sound for spelling errors while typing", "playSoundForSpellingErrors", False),
	("handleKeysFromOtherApps", "check", "Handle keys from other applications", "handleInjectedKeys", False),
	("multiPressTimeout", "slider", "Multiple key press timeout", "multiPressTimeout", False),
]

PANELS = {
	"speech": SPEECH_CONTROLS,
	"keyboard": KEYBOARD_CONTROLS,
}


def _label(msgid):
	"""NVDA's own translation of one label, or the English text if the port has no translation."""
	try:
		translated = _(msgid)  # noqa: F821 - installed by languageHandler at boot
	except Exception:
		return msgid
	return translated or msgid


def categories():
	"""The category list NVDA shows, in NVDA's order, with a plain state for each."""
	out = []
	for identifier, msgid, ported, reason in CATEGORIES:
		out.append(
			{
				"id": identifier,
				"label": _label(msgid),
				"msgid": msgid,
				"ported": bool(ported),
				"reason": "" if ported else _p(reason),
			},
		)
	return out


def panel(identifier):
	"""One panel's controls, in NVDA's order, with NVDA's labels and this port's state."""
	controls = PANELS.get(str(identifier))
	if controls is None:
		return []
	out = []
	for identifier_, kind, msgid, key, implemented in controls:
		out.append(
			{
				"id": identifier_,
				"kind": kind,
				"label": _label(msgid),
				"msgid": msgid,
				"key": key,
				"implemented": bool(implemented),
			},
		)
	return out


def describe():
	"""Everything the settings window needs to draw itself, as JSON."""
	try:
		return json.dumps(
			{
				"title": _label("NVDA settings"),
				"categories": categories(),
				"panels": {name: panel(name) for name in PANELS},
				"buttons": {
					"ok": _label("OK"),
					"cancel": _label("Cancel"),
					"apply": _label("Apply"),
				},
			},
			ensure_ascii=False,
		)
	except Exception:
		_diag.log("settings layout failed: " + traceback.format_exc())
		return json.dumps({"categories": [], "panels": {}, "error": traceback.format_exc()})


# --- Cancel has to mean something ---------------------------------------


_SNAPSHOT_KEYS = (
	"rate",
	"pitch",
	"volume",
	"inflection",
	"variant",
	"rateBoost",
	"spelling",
	"capPitch",
	"sayCap",
	"beepCaps",
	"autoLanguage",
	"autoDialect",
	"reportLanguage",
	"reportNotSupportedLanguage",
	"delayedCharacterDescriptions",
	"symbolLevel",
	"echoChars",
	"echoWords",
	"cldrData",
	"modernRegex",
	"synth",
	"voice",
)


def snapshot():
	"""Every value the settings window can change, as it is right now.

	NVDA's Cancel discards what you changed, so the window needs a point to return to. This is
	that point: taken when a panel opens, restored if the user cancels.
	"""
	import reader

	try:
		values = json.loads(reader.get_settings())
	except Exception:
		_diag.log("settings snapshot failed: " + traceback.format_exc())
		return json.dumps({"ok": False})
	kept = {key: values[key] for key in _SNAPSHOT_KEYS if key in values}
	kept["ok"] = True
	return json.dumps(kept, ensure_ascii=False)


def restore(payload):
	"""Put every value in the snapshot back, so Cancel really cancels."""
	import reader

	try:
		values = payload if isinstance(payload, dict) else json.loads(payload)
	except Exception:
		_diag.log("settings restore: unreadable snapshot")
		return "The settings snapshot is not valid"
	failures = []
	for key, value in values.items():
		if key == "ok" or key not in _SNAPSHOT_KEYS:
			continue
		result = reader.set_setting(key, value)
		if result != "ok":
			failures.append(key + ": " + str(result))
	if failures:
		_diag.log("settings restore incomplete: " + "; ".join(failures))
		return "Not every setting was returned: " + "; ".join(failures)
	return "ok"
