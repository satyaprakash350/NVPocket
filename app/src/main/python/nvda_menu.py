"""NVDA's own menu, as this port can offer it.

The structure and every name come from NVDA: the main menu holds Preferences, Tools and
Help, preferences hold NVDA's settings categories, the tools hold NVDA's tools, and the help holds
NVDA's help items. Anything NVDA has that this port cannot do is listed with the reason instead
of being dropped, so the menu never pretends.
"""

import json

from port_strings import _p

# Every item: id, title, depth, kind, target, reason.
# kind is one of: section (open a screen here), command (run a command), info (speak something),
# unavailable (say why), header (a group title).
ITEMS = [
	("menu", "NVDA menu", 0, "header", "", ""),

	("preferences", "Preferences", 1, "header", "preferences", ""),
	("settings_speech", "Speech", 2, "section", "settings_speech", ""),
	("settings_gestures", "Customize NVDA gestures", 2, "section", "gestures", ""),
	("settings_keyboard", "Keyboard", 2, "section", "settings_keyboard", ""),
	("settings_general", "General", 2, "unavailable", "",
		"This port has no general settings yet: NVDA keeps the language and saving on exit there, and neither means anything here"),
	("settings_braille", "Braille", 2, "unavailable", "",
		"Braille is not supported in this port"),
	("settings_mouse", "Mouse", 2, "unavailable", "",
		"Android has no mouse, and touch is handled by the screen reader itself"),
	("settings_review", "Review Cursor", 2, "unavailable", "",
		"NVDA's review cursor is not ported; navigation here is on Android's accessibility tree"),
	("settings_object", "Object Presentation", 2, "unavailable", "",
		"Object presentation settings decide what NVDA says about roles and states, and are not ported yet"),
	("settings_browse", "Browse Mode", 2, "unavailable", "",
		"Browse mode belongs to desktop web browsers and has no counterpart here"),
	("settings_formatting", "Document Formatting", 2, "unavailable", "",
		"Reporting formatting needs office documents, which are outside this port's scope"),
	("settings_audio", "Audio", 2, "unavailable", "",
		"Ducking other audio while speaking is not ported; the output here goes straight to AudioTrack"),
	("settings_touch", "Touch Interaction", 2, "unavailable", "",
		"Touch interaction here is Android's own, and its settings live in accessibility settings"),
	("settings_advanced", "Advanced", 2, "unavailable", "",
		"NVDA's advanced settings are for debugging and experiments, and are not ported"),
	("settings_addonstore", "Add-on Store", 2, "section", "store", ""),

	("tools", "Tools", 1, "header", "", ""),
	("tools_log", "Log report", 2, "section", "report", ""),
	("tools_exportlog", "Export log", 2, "command", "EXPORT_LOG", ""),
	("tools_addons", "Add-on manager", 2, "section", "addons", ""),
	("tools_saveconfig", "Save configuration", 2, "command", "SAVE_CONFIGURATION", ""),
	("tools_braillekb", "Braille keyboard", 2, "unavailable", "", "Braille is not supported in this port"),
	("tools_portable", "Create portable copy", 2, "unavailable", "",
		"A portable copy belongs to NVDA on Windows and has no counterpart in an Android app"),
	("tools_exit", "Exit", 2, "unavailable", "",
		"The app does not exit itself; turn the screen reader off in accessibility settings"),

	("help", "Help", 1, "header", "", ""),
	("help_guide", "User guide", 2, "unavailable", "",
		"The user guide is a page bundle for the desktop and is not included in the app"),
	("help_commands", "Keyboard commands", 2, "section", "gestures", ""),
	("help_whatsnew", "What's new", 2, "unavailable", "", "The list of changes is not included in the app"),
	("help_about", "About", 2, "info", "about", ""),
]


def menu():
	"""The whole menu as a flat list with a depth, so a phone screen can draw it in order."""
	items = []
	for identifier, title, depth, kind, target, reason in ITEMS:
		items.append(
			{
				"id": identifier,
				"title": _p(title),
				"depth": depth,
				"kind": kind,
				"target": target,
				"reason": _p(reason) if reason else "",
			},
		)
		if identifier == "tools_addons":
			# NVDA puts an add-on's own menu items in the Tools menu, right after the manager.
			for item in _addon_items():
				items.append(
					{
						"id": "addon_" + str(item["id"]),
						"title": item["label"],
						"depth": 2,
						"kind": "command",
						"target": "ADDON_MENU_" + str(item["id"]),
						"reason": "",
					},
				)
	return json.dumps({"items": items})


def _addon_items():
	try:
		import android_menu

		return android_menu.contributions()
	except Exception:
		return []


def about():
	"""What NVDA's about box would say here, in the same words."""
	import platform
	import buildVersion

	parts = [
		_p("About"),
		_p("NVDA version: ") + str(getattr(buildVersion, "version", "?")),
		_p("Python: ") + platform.python_version(),
	]
	return "\n".join(parts)
