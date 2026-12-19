"""Android speech driver for NVDA: speaks through the phone's own text to speech engines.

This driver is the reason the port is usable without eSpeak. It lists every engine installed on
the phone and every voice of every engine, so a Code Factory Eloquence engine, a Samsung engine or
Google's engine is a choice the user can make, not something the app has to bundle.

The choice is kept in a small file next to NVDA's configuration rather than inside NVDA's config:
NVDA's settings schema is a Windows one and adding keys to it would have to be done in NVDA's own
defaults file, which this port deliberately leaves alone.

What is passed to the engine, every time:
- the engine, by package name, chosen once and reused;
- the voice, by the name the engine reports for it, which is what carries the language;
- rate and pitch as multipliers, from NVDA's 0-100 settings;
- volume as a per-utterance parameter, because Android has no engine-wide volume;
- a per-utterance id, so a late callback from an older utterance cannot release the new one's
  indexes in NVDA's speech manager.
"""

import json
import os
import threading
import traceback
from collections import OrderedDict

from java import jclass

import synthDriverHandler
from speech.commands import IndexCommand
from port_strings import _p

SpeechBridge = jclass("io.sp.nvpocket.SpeechBridge")

DEFAULT_VOICE = "default"
"""The voice id that means "whatever the phone's default engine does"."""


def _reportFailure(message: str):
    """Make a failure of the Android bridge visible in the app log instead of swallowing it."""
    try:
        import reader

        reader.lines.append("TTS ERROR: " + message)
    except Exception:
        pass


def _notifyFinished(indexes: list[int]):
    """Tell NVDA's speech manager this utterance is over.

    NVDA tracks the indexes it sent and waits for them to come back before it
    releases the next utterance, so both notifications are required.
    """
    synth = synthDriverHandler.getSynth()
    for index in indexes:
        try:
            synthDriverHandler.synthIndexReached.notify(synth=synth, index=index)
        except Exception:
            pass
    try:
        synthDriverHandler.synthDoneSpeaking.notify(synth=synth)
    except Exception:
        pass


# ---------------------------------------------------------------------------- saved choice


def _statePath():
    """Where the engine and voice choice lives: beside NVDA's configuration."""
    try:
        from NVDAState import WritePaths

        return os.path.join(str(WritePaths.configDir), "android-tts.json")
    except Exception:
        return ""


def _loadState() -> dict:
    path = _statePath()
    if not path:
        return {}
    try:
        with open(path, encoding="utf-8") as handle:
            data = json.load(handle)
        return data if isinstance(data, dict) else {}
    except Exception:
        return {}


def _saveState(state: dict):
    path = _statePath()
    if not path:
        return
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8") as handle:
            json.dump(state, handle, ensure_ascii=False)
    except Exception:
        _reportFailure("could not save the Android speech choice: " + traceback.format_exc().splitlines()[-1])


# ---------------------------------------------------------------------------- engine and voice lists


def _engines() -> list[dict]:
    """Every engine the phone reports, as dictionaries. Never raises."""
    try:
        return json.loads(SpeechBridge.engines() or "[]")
    except Exception:
        _reportFailure("engine list: " + traceback.format_exc().splitlines()[-1])
        return []


_voiceCache: dict[str, list[dict]] = {}


def _voices(engine: str) -> list[dict]:
    """Every voice of one engine. Blocks for up to two seconds while the engine initialises.

    The answer is cached: binding an engine to list its voices is the most expensive call in the
    speech path, and the list cannot change while the app is running.
    """
    if engine in _voiceCache:
        return _voiceCache[engine]
    try:
        voices = json.loads(SpeechBridge.voices(engine) or "[]")
    except Exception:
        _reportFailure("voice list: " + traceback.format_exc().splitlines()[-1])
        voices = []
    if voices:
        _voiceCache[engine] = voices
    return voices


def _eloquenceEngine(engines: list[dict]) -> str:
    """The package name of an Eloquence engine, if the phone has one installed.

    Code Factory's engine registers with Android like any other text to speech engine, so it is
    found the same way. Only its presence is checked here: nothing of it is bundled or shipped.
    """
    for engine in engines:
        name = str(engine.get("name") or "")
        label = str(engine.get("label") or "")
        if "eloquence" in name.lower() or "eloquence" in label.lower():
            return name
    return ""


def _defaultEngine() -> str:
    """The engine to use when the user has not chosen one.

    Eloquence when the phone has it, because that is the engine most screen reader users on
    Android install deliberately; otherwise the phone's own default engine, which is what the
    user already hears elsewhere.
    """
    engines = _engines()
    eloquence = _eloquenceEngine(engines)
    if eloquence:
        return eloquence
    for engine in engines:
        if engine.get("default"):
            return str(engine.get("name") or "")
    return ""


def _bestVoice(engine: str, language: str) -> str:
    """The name of the voice in [engine] that speaks [language], or "" when there is none."""
    wanted = (language or "").split("_")[0].split("-")[0].lower()
    if not wanted:
        return ""
    best = ""
    for voice in _voices(engine):
        locale = str(voice.get("locale") or "").lower()
        if not locale.startswith(wanted):
            continue
        # A local voice beats a network one, and a higher quality beats a lower one.
        score = 0
        if not voice.get("network"):
            score += 2
        try:
            score += int(voice.get("quality") or 0)
        except Exception:
            pass
        if not best or score > best[0]:
            best = (score, str(voice.get("name") or ""))
    return best[1] if best else ""


def _voiceId(engine: str, voice: str) -> str:
    return engine + "|" + voice if engine and voice else DEFAULT_VOICE


def _splitVoiceId(value: str) -> tuple[str, str]:
    text = str(value or "")
    if "|" in text:
        engine, _, voice = text.partition("|")
        return engine, voice
    return "", ""


class SynthDriver(synthDriverHandler.SynthDriver):
    """Android text to speech, with every installed engine and voice available."""

    name = "androidTts"
    description = _("Android speech")

    _pendingIndexes: "OrderedDict[str, list[int]]"
    _nextUtterance: int
    _lock: threading.RLock

    def __init__(self):
        super().__init__()
        self._pendingIndexes = OrderedDict()
        self._nextUtterance = 0
        self._lock = threading.RLock()
        self._rate = 50
        self._pitch = 50
        self._volume = 100
        self._engine = ""
        self._voice = DEFAULT_VOICE
        self._start()

    @classmethod
    def check(cls):
        """Available when the phone has at least one text to speech engine.

        An engine that has not finished initialising still counts: it answers within a couple of
        seconds, and refusing the synthesizer here would leave the user with no speech at all.
        """
        try:
            return bool(_engines()) or bool(SpeechBridge.isReady())
        except Exception:
            return False

    def _start(self):
        """Apply the saved engine and voice, or pick sensible ones on the first run."""
        state = _loadState()
        if "engine" in state:
            # An explicit choice wins, including "the phone's default engine", which is stored as
            # an empty package name. Only a first run has no key at all.
            engine = str(state.get("engine") or "")
        else:
            engine = _defaultEngine()
        if engine:
            try:
                SpeechBridge.setEngine(engine)
            except Exception:
                _reportFailure("setEngine: " + traceback.format_exc().splitlines()[-1])
        self._engine = engine

        voice = str(state.get("voice") or "")
        # On a first run the engine's own default voice is used. Probing for the best voice means
        # binding the engine and waiting for its list, which cost two seconds at every start for a
        # choice the user is about to make himself in the speech settings, where the full list of
        # every engine's voices is built.
        if voice:
            try:
                SpeechBridge.setVoice(voice)
            except Exception:
                _reportFailure("setVoice: " + traceback.format_exc().splitlines()[-1])
        self._voice = _voiceId(engine, voice)

    def _readerLanguage(self) -> str:
        try:
            import languageHandler

            return str(languageHandler.getLanguage() or "")
        except Exception:
            return ""

    supportedSettings = frozenset(
        (
            synthDriverHandler.SynthDriver.VoiceSetting(),
            synthDriverHandler.SynthDriver.LanguageSetting(),
            synthDriverHandler.SynthDriver.RateSetting(),
            synthDriverHandler.SynthDriver.PitchSetting(),
            synthDriverHandler.SynthDriver.VolumeSetting(),
        ),
    )

    supportedCommands = frozenset((IndexCommand,))

    def allVoices(self) -> OrderedDict:
        """Every voice of every installed engine, for the settings screen only.

        This is the expensive list: each engine has to be bound before it can answer, and it is
        paid once, when the user opens the speech settings, never during the boot.
        """
        voices: OrderedDict = OrderedDict()
        voices[DEFAULT_VOICE] = synthDriverHandler.VoiceInfo(
            DEFAULT_VOICE,
            _p("Android default engine"),
            self._readerLanguage() or None,
        )
        for engine in _engines():
            name = str(engine.get("name") or "")
            label = str(engine.get("label") or name)
            for voice in _voices(name):
                identifier = _voiceId(name, str(voice.get("name") or ""))
                if identifier == DEFAULT_VOICE:
                    continue
                locale = str(voice.get("locale") or "")
                shown = str(voice.get("displayName") or voice.get("name") or "")
                voices[identifier] = synthDriverHandler.VoiceInfo(
                    identifier,
                    label + ": " + shown if shown else label,
                    locale or None,
                )
        return voices

    def _getAvailableVoices(self) -> OrderedDict:
        """The voices NVDA may use: the default entry, plus the current engine's voices.

        Only the current engine is asked. Each engine costs up to two seconds to answer,
        because it has to be bound before it can list anything, and NVDA calls this method
        every time the synthesizer is set, including twice during the boot. With the eight
        engines installed on this phone that held the reader silent for sixteen seconds,
        twice. The full cross-engine list is a settings-screen concern: the speech panel asks
        the Android bridge directly, engine by engine, while the user waits for it on purpose.
        """
        voices: OrderedDict = OrderedDict()
        voices[DEFAULT_VOICE] = synthDriverHandler.VoiceInfo(
            DEFAULT_VOICE,
            _p("Android default engine"),
            self._readerLanguage() or None,
        )

        current = self._engine or _defaultEngine()
        if not current:
            return voices
        for voice in _voices(current):
            identifier = _voiceId(current, str(voice.get("name") or ""))
            if identifier == DEFAULT_VOICE:
                continue
            locale = str(voice.get("locale") or "")
            label = str(voice.get("displayName") or voice.get("name") or "")
            voices[identifier] = synthDriverHandler.VoiceInfo(
                identifier,
                label,
                locale or None,
            )
        return voices

    def _get_voice(self):
        return self._voice or DEFAULT_VOICE

    def _set_voice(self, value):
        """Switch to a voice, and to its engine when the voice belongs to another one."""
        identifier = str(value or DEFAULT_VOICE)
        self._voice = identifier
        if identifier == DEFAULT_VOICE:
            # "Default" means the phone's own default engine, not the engine this port would
            # have picked on its own.
            SpeechBridge.setEngine("")
            self._engine = ""
            _saveState({"engine": "", "voice": ""})
            return

        engine, voice = _splitVoiceId(identifier)
        if engine and engine != self._engine:
            try:
                SpeechBridge.setEngine(engine)
            except Exception:
                _reportFailure("setEngine: " + traceback.format_exc().splitlines()[-1])
            self._engine = engine
        try:
            SpeechBridge.setVoice(voice)
        except Exception:
            _reportFailure("setVoice: " + traceback.format_exc().splitlines()[-1])
        _saveState({"engine": engine, "voice": voice})

    def _get_language(self):
        return None

    def _set_language(self, language):
        """Speak [language], choosing a voice that has it.

        The current engine is tried first, so a multilingual engine keeps its voice quality. When
        it has nothing for that language, every other installed engine is asked, and the first one
        that can speak it is switched to. That is what makes automatic language switching work on
        Android, where a voice, not the engine, carries the language.
        """
        wanted = str(language or "")
        if not wanted:
            return
        engine = self._engine or _defaultEngine()
        voice = _bestVoice(engine, wanted)
        if voice:
            self._voice = _voiceId(engine, voice)
            SpeechBridge.setVoice(voice)
            _saveState({"engine": engine, "voice": voice})
            return
        for candidate in _engines():
            name = str(candidate.get("name") or "")
            if not name or name == engine:
                continue
            voice = _bestVoice(name, wanted)
            if voice:
                self._engine = name
                self._voice = _voiceId(name, voice)
                SpeechBridge.setEngine(name)
                SpeechBridge.setVoice(voice)
                _saveState({"engine": name, "voice": voice})
                return
        _reportFailure("no voice speaks " + wanted)

    def _get_rate(self):
        return self._rate

    def _set_rate(self, value):
        # NVDA's rate is 0 to 100. Android's engine takes a multiplier, where 1.0 is the
        # normal speed, so 50 stays the middle and the ends of the slider stay usable.
        self._rate = int(value)
        scale = max(0.5, min(3.0, self._rate / 50.0))
        try:
            SpeechBridge.setRate(scale)
        except Exception:
            _reportFailure(traceback.format_exc().splitlines()[-1])

    def _get_pitch(self):
        return self._pitch

    def _set_pitch(self, value):
        # NVDA's pitch is 0 to 100 with 50 in the middle, which is Android's 0.5 to 2.0 centred on 1.0.
        self._pitch = int(value)
        scale = max(0.5, min(2.0, self._pitch / 50.0))
        try:
            SpeechBridge.setPitch(scale)
        except Exception:
            _reportFailure(traceback.format_exc().splitlines()[-1])

    def _get_volume(self):
        return self._volume

    def _set_volume(self, value):
        # Android has no engine-wide volume, so it is applied to each utterance instead.
        self._volume = int(value)
        try:
            SpeechBridge.setVolume(max(0.0, min(1.0, self._volume / 100.0)))
        except Exception:
            _reportFailure(traceback.format_exc().splitlines()[-1])

    def speak(self, speechSequence):
        indexes = []
        parts = []
        for item in speechSequence:
            if isinstance(item, IndexCommand):
                indexes.append(item.index)
            elif isinstance(item, str):
                parts.append(item)
        text = " ".join(parts).strip()
        if not text:
            _notifyFinished(indexes)
            return
        with self._lock:
            self._nextUtterance += 1
            utteranceId = "nvda-%d" % self._nextUtterance
            self._pendingIndexes[utteranceId] = indexes
        if not SpeechBridge.isAttached():
            with self._lock:
                self._pendingIndexes.pop(utteranceId, None)
            _reportFailure("SpeechBridge is not attached")
            _notifyFinished(indexes)
            return
        try:
            SpeechBridge.speak(text, utteranceId)
        except Exception:
            with self._lock:
                self._pendingIndexes.pop(utteranceId, None)
            _reportFailure(traceback.format_exc().splitlines()[-1])
            _notifyFinished(indexes)

    def onUtteranceDone(self, utteranceId=None):
        """Called from Kotlin when the Android engine finishes one utterance.

        Each utterance has its own index list, so a stop callback from an older
        utterance can never release the indexes of the new one."""
        indexes = None
        with self._lock:
            if utteranceId:
                indexes = self._pendingIndexes.pop(utteranceId, None)
            elif self._pendingIndexes:
                _, indexes = self._pendingIndexes.popitem(last=False)
        if indexes is None:
            return
        _notifyFinished(indexes)

    def cancel(self):
        with self._lock:
            self._pendingIndexes.clear()
        try:
            SpeechBridge.stop()
        except Exception:
            _reportFailure(traceback.format_exc().splitlines()[-1])


_LOCALES = {
    "af": "Afrikaans",
    "am": "Amharic",
    "ar": "Arabic",
    "bg": "Bulgarian",
    "bn": "Bengali",
    "ca": "Catalan",
    "cs": "Czech",
    "da": "Danish",
    "de": "German",
    "el": "Greek",
    "en": "English",
    "es": "Spanish",
    "et": "Estonian",
    "fa": "Persian",
    "fi": "Finnish",
    "fil": "Filipino",
    "fr": "French",
    "gu": "Gujarati",
    "he": "Hebrew",
    "hi": "Hindi",
    "hr": "Croatian",
    "hu": "Hungarian",
    "id": "Indonesian",
    "it": "Italian",
    "ja": "Japanese",
    "kn": "Kannada",
    "ko": "Korean",
    "lt": "Lithuanian",
    "lv": "Latvian",
    "ml": "Malayalam",
    "mr": "Marathi",
    "ms": "Malay",
    "nl": "Dutch",
    "no": "Norwegian",
    "pa": "Punjabi",
    "pl": "Polish",
    "pt": "Portuguese",
    "ro": "Romanian",
    "ru": "Russian",
    "sk": "Slovak",
    "sl": "Slovenian",
    "sr": "Serbian",
    "sv": "Swedish",
    "sw": "Swahili",
    "ta": "Tamil",
    "te": "Telugu",
    "th": "Thai",
    "tr": "Turkish",
    "uk": "Ukrainian",
    "ur": "Urdu",
    "vi": "Vietnamese",
    "zh": "Chinese",
}
"""Language names, so a voice reads "English, India" instead of "en-IN".

NVDA has a fuller table of its own, but it is keyed by its Windows language names and would need
the whole language handler to be up; this is the short list a phone engine can actually offer.
"""


def _spokenLocale(tag: str) -> str:
    """A BCP 47 tag as words: "en-IN" becomes "English, India"."""
    text = str(tag or "")
    if not text:
        return ""
    parts = text.replace("_", "-").split("-")
    language = _LOCALES.get(parts[0].lower())
    if not language:
        return text
    if len(parts) == 1:
        return language
    region = parts[-1]
    if len(region) == 2 and region.isalpha():
        return language + ", " + region.upper()
    return language + ", " + region
