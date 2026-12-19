"""The port's own messages, in the phone's language.

NVDA's strings come from NVDA's own translation bundle, so they already follow the language the
language handler is set to. What NVDA does not have is the text this port adds: the command names
it invented, the reasons a settings category is not ported, the answers the add-on manager gives.
Those used to be Arabic literals spread through the source, which made the app speak Arabic on
every phone.

Now the English sentence is the message, written where it is used, and this module holds the
Arabic translation of it. A missing translation falls back to English, so a new message can never
crash a screen; it only reads in English until someone translates it.
"""

import re

_current = "en"
"""The language code the reader booted with, for example "en" or "ar"."""

_ARABIC = {
    # ---- command names (nvda_commands.py)
    "Move to previous object": "تحريك مؤشر NVDA إلى الكائن السابق",
    "Move to next object": "تحريك مؤشر NVDA إلى الكائن التالي",
    "Move to the first item on screen": "الانتقال إلى أول عنصر في الشاشة",
    "Move to the last item on screen": "الانتقال إلى آخر عنصر في الشاشة",
    "Move to previous container": "الانتقال إلى الحاوية السابقة",
    "Move to next container": "الانتقال إلى الحاوية التالية",
    "Move to previous window": "الانتقال إلى النافذة السابقة",
    "Move to next window": "الانتقال إلى النافذة التالية",
    "Perform the default action on the current item": "تنفيذ الإجراء الافتراضي على العنصر الحالي",
    "Double tap the current item": "النقر مرتين على العنصر الحالي",
    "Long tap the current item": "النقر المطوّل على العنصر الحالي",
    "Read continuously from the top": "القراءة المتصلة من الأعلى",
    "Read continuously": "القراءة المتصلة",
    "Review: move to previous character": "النقل إلى الحرف السابق في المراجعة",
    "Review: move to next character": "النقل إلى الحرف التالي في المراجعة",
    "Review: move to previous word": "النقل إلى الكلمة السابقة في المراجعة",
    "Review: move to next word": "النقل إلى الكلمة التالية في المراجعة",
    "Review: move to previous line": "النقل إلى السطر السابق في المراجعة",
    "Review: move to next line": "النقل إلى السطر التالي في المراجعة",
    "Review: report current line": "الإعلان عن سطر المراجعة الحالي",
    "Review: switch to next mode": "التبديل إلى وضع المراجعة التالي",
    "Review: switch to previous mode": "التبديل إلى وضع المراجعة السابق",
    "Report current focus": "الإبلاغ عن التركيز الحالي",
    "Read clipboard text": "قراءة نص الحافظة",
    "Export the log to the Downloads folder": "تصدير السجل إلى مجلد التنزيلات",
    "Copy last spoken to clipboard": "نسخ آخر ما نُطق إلى الحافظة",
    "Read current line": "قراءة السطر الحالي",
    "Read current selection": "قراءة التحديد الحالي",
    "Read current item": "قراءة العنصر الحالي",
    "Repeat last spoken phrase": "إعادة قراءة آخر رسالة منطوقة",
    "Spell last spoken phrase": "تهجئة آخر رسالة منطوقة",
    "Pause or resume speech": "إيقاف النُطق مؤقتاً أو استئنافه",
    "Cycle speech modes": "التنقل بين أوضاع النطق",
    "Turn speech on or off": "تفعيل النُطق أو تعطيله",
    "Select next setting in the settings ring": "اختيار الإعداد التالي في حلقة الإعدادات",
    "Select previous setting in the settings ring": "اختيار الإعداد السابق في حلقة الإعدادات",
    "Increase the selected setting": "زيادة قيمة الإعداد المحدد",
    "Decrease the selected setting": "إنقاص قيمة الإعداد المحدد",
    "Scroll forward": "التمرير للأمام",
    "Scroll back": "التمرير للخلف",
    "Scroll up": "التمرير للأعلى",
    "Scroll down": "التمرير للأسفل",
    "Scroll right": "التمرير لليمين",
    "Scroll left": "التمرير لليسار",
    "Home": "الرئيسية",
    "Back": "الرجوع",
    "Recent apps": "التطبيقات الأخيرة",
    "Notification shade": "لوحة الإشعارات",
    "Quick settings": "الإعدادات السريعة",
    "Report the time and date": "الإعلان عن الوقت والتاريخ",
    "Report battery state": "الإعلان عن حالة البطارية",
    "Report the current window title": "الإعلان عن عنوان النافذة الحالية",
    "Increase volume": "رفع الصوت",
    "Decrease volume": "خفض الصوت",
    "Copy": "نسخ",
    "Cut": "قص",
    "Paste": "لصق",
    "Save configuration": "حفظ التعديلات",
    "Show the NVDA menu": "إظهار قائمة NVDA",
    "Object review": "مراجعة الكائن",
    "Document review": "مراجعة المستند",
    "Screen review": "مراجعة الشاشة",

    # ---- NVDA menu (nvda_menu.py)
    "NVDA menu": "قائمة NVDA",
    "Preferences": "تفضيلات",
    "Customize NVDA gestures": "تخصيص اختصارات NVDA",
    "Tools": "أدوات",
    "Help": "مساعدة",
    "Log report": "سجل التقارير",
    "Export log": "تصدير السجل",
    "Add-on manager": "مدير الإضافات",
    "Braille keyboard": "لوحة مفاتيح برايل",
    "Create portable copy": "إنشاء نسخة محمولة",
    "Exit": "الخروج من البرنامج",
    "User guide": "دليل الاستخدام",
    "Keyboard commands": "قائمة مفاتيح الاختصار",
    "What's new": "سجلّ المستجدات",
    "About": "نبذة عن البرنامج",
    "NVDA version: ": "إصدار NVDA: ",
    "Python: ": "بايثون: ",
    "This port has no general settings yet: NVDA keeps the language and saving on exit there, and neither means anything here": "لا توجد إعدادات عامة في هذا المنفذ بعد: NVDA فيها اللغة وحفظ الإعدادات عند الخروج، ولا معنى لها هنا",
    "Braille is not supported in this port": "لا يوجد دعم برايل في هذا المنفذ",
    "Android has no mouse, and touch is handled by the screen reader itself": "لا فأرة في أندرويد، واللمس يعالجه قارئ الشاشة نفسه",
    "NVDA's review cursor is not ported; navigation here is on Android's accessibility tree": "مؤشّر استعراض NVDA لم يُنقل؛ التنقل هنا على شجرة إمكانية الوصول في أندرويد",
    "Object presentation settings decide what NVDA says about roles and states, and are not ported yet": "إعدادات عرض الكائن تخصّ ما ينطقه NVDA عن الأدوار والحالات، ولم تُنقل بعد",
    "Browse mode belongs to desktop web browsers and has no counterpart here": "نمط التصفح خاص بمتصفحات الويب على الحاسوب، ولا مقابل له هنا",
    "Reporting formatting needs office documents, which are outside this port's scope": "الإعلان عن التنسيق يحتاج مستندات مكتبية، وهي خارج نطاق هذا المنفذ",
    "Ducking other audio while speaking is not ported; the output here goes straight to AudioTrack": "خفض الأصوات الأخرى عند النُطق غير منقول؛ مخرج الصوت هنا مباشر إلى AudioTrack",
    "Touch interaction here is Android's own, and its settings live in accessibility settings": "التفاعل باللمس هنا هو تفاعل أندرويد نفسه، وإعداداته في إعدادات إمكانية الوصول",
    "NVDA's advanced settings are for debugging and experiments, and are not ported": "الإعدادات المتقدمة في NVDA تخصّ التصحيح والتجارب، ولم تُنقل",
    "A portable copy belongs to NVDA on Windows and has no counterpart in an Android app": "النسخة المحمولة خاصة بـ NVDA على ويندوز، ولا مقابل لها في تطبيق أندرويد",
    "The app does not exit itself; turn the screen reader off in accessibility settings": "لا يخرج التطبيق نفسه؛ أوقف قارئ الشاشة من إعدادات إمكانية الوصول",
    "The user guide is a page bundle for the desktop and is not included in the app": "دليل الاستخدام ملف صفحات على الحاسوب، ولم يُضمَّن في التطبيق",
    "The list of changes is not included in the app": "لم يُضمَّن سجلّ المستجدات في التطبيق",

    # ---- settings category reasons (nvda_settings_layout.py)
    "Not ported yet: NVDA's general settings (language, save configuration on exit, check for updates).": "لم يُنقل بعد: إعدادات NVDA العامة (اللغة، حفظ الإعدادات عند الخروج، فحص التحديثات).",
    "Not ported yet: there is no braille output and no braille input in this port.": "لم يُنقل بعد: لا إخراج برايل ولا إدخال برايل في هذا المنفذ.",
    "Not ported yet: no ducking of other apps, no audio splitting and no output device choice.": "لم يُنقل بعد: لا خفض لأصوات التطبيقات ولا تقسيم للصوت ولا اختيار لجهاز الخروج.",
    "Not ported yet: no usage statistics and no privacy settings in this port.": "لم يُنقل بعد: لا إحصاءات استخدام ولا إعدادات خصوصية في هذا المنفذ.",
    "Not ported yet: no visual highlighting and no screen curtain.": "لم يُنقل بعد: لا تمييز بصري ولا ستارة شاشة.",
    "Not ported yet: magnification is not ported to this port.": "لم يُنقل بعد: التكبير غير منقول إلى هذا المنفذ.",
    "Not applicable: Android has no mouse.": "لا ينطبق: لا فأرة في أندرويد.",
    "Not ported yet: NVDA's four touch modes are not ported, and touch here is handled by Android.": "لم يُنقل بعد: أوضاع اللمس الأربعة في NVDA غير منقولة، واللمس هنا يعالجه أندرويد.",
    "Not ported yet: the review cursor itself is not ported.": "لم يُنقل بعد: مؤشر الاستعراض نفسه غير منقول.",
    "Not ported yet: what NVDA says about roles and states is built in Kotlin here, not in NVDA settings.": "لم يُنقل بعد: ما ينطقه NVDA عن الأدوار والحالات يُبنى هنا في Kotlin لا في إعدادات NVDA.",
    "Not applicable: specific to typing Asian characters on Windows.": "لا ينطبق: خاص بكتابة الأحرف الآسيوية على ويندوز.",
    "Not ported yet: browse mode and web navigation are not ported.": "لم يُنقل بعد: نمط التصفح والتنقل في الويب غير منقولين.",
    "Not ported yet: reporting formatting needs a document model that does not exist here.": "لم يُنقل بعد: الإعلان عن التنسيق يحتاج نموذج مستند غير موجود.",
    "Not ported yet: needs a document model that does not exist here.": "لم يُنقل بعد: يحتاج نموذج مستند غير موجود.",
    "Not ported yet: reading mathematical content is not ported.": "لم يُنقل بعد: قراءة المحتوى الرياضي غير منقولة.",
    "Not ported yet: the store here reads the stable channel only, with no channel or update notification settings.": "لم يُنقل بعد: المتجر عندنا يقرأ القناة الثابتة فقط، بلا إعدادات قناة أو إشعارات تحديث.",
    "Not ported yet: remote access is not ported.": "لم يُنقل بعد: الوصول عن بعد غير منقول.",
    "Not applicable: optical recognition here is specific to Windows.": "لا ينطبق: التعرّف الضوئي هنا خاص بويندوز.",
    "Not ported yet: NVDA's advanced settings are for debugging and experiments.": "لم يُنقل بعد: الإعدادات المتقدمة في NVDA تخصّ التصحيح والتجارب.",

    # ---- add-on manager (addon_manager.py)
    "Needs a newer NVDA (%s or later)": "يحتاج نسخة NVDA أحدث (%s أو ما بعده)",
    "It was last tested on NVDA %s, and this build requires %s or later": "آخر اختبار له كان على NVDA %s، وهذا البناء يتطلب %s أو أحدث",
    "Incompatible": "غير متوافقة",
    ", its component failed to load: ": "، تعذّر تحميل مكوّنه: ",
    "unknown error": "خطأ غير معروف",
    "The file does not exist": "الملف غير موجود",
    "This file has no manifest.ini, so it is not an NVDA add-on bundle": "هذا الملف لا يحتوي manifest.ini، فليس حزمة إضافة NVDA",
    "This is not an NVDA add-on file": "هذا ليس ملف إضافة NVDA",
    "The add-on failed to install, see the diagnostic report": "فشل تثبيت الإضافة، انظر تقرير التشخيص",
    "The add-on is not valid: ": "الإضافة غير صالحة: ",
    "The add-on install did not finish and the old version was not replaced. See the diagnostic report": "لم يكتمل تثبيت الإضافة، ولم تُستبدل النسخة القديمة. انظر تقرير التشخيص",
    "The add-on data is not valid: ": "بيانات الإضافة غير صالحة: ",
    "Install failed, see the diagnostic report": "فشل التثبيت، انظر تقرير التشخيص",
    "The add-on does not exist": "الإضافة غير موجودة",
    "Could not change it, see the diagnostic report": "تعذّر التغيير، انظر تقرير التشخيص",
    "Could not remove it, see the diagnostic report": "تعذّر الحذف، انظر تقرير التشخيص",
    "The add-on is running now, without restarting the screen reader.": "الإضافة تعمل مباشرة، دون إعادة تشغيل قارئ الشاشة.",

    # ---- add-on store (addon_store.py)
    "There is no file to install": "لا يوجد ملف للتنصيب",
    "The downloaded file does not match the checksum the store gave, so it was not installed": "الملف الذي نُزّل لا يطابق البصمة التي يعطيها المتجر، فلم يُنصَّب",
    "Could not read the add-on data": "تعذّرت قراءة بيانات الإضافة",

    # ---- review cursor (review_cursor.py)
    "The content is not valid": "المحتوى غير صالح",
    "Unknown review mode: ": "وضع مراجعة غير معروف: ",
    "Unknown review unit: ": "وحدة مراجعة غير معروفة: ",
    "There is no text to review": "لا يوجد نص للمراجعة",

    # ---- menu labels that NVDA also has, kept here so the menu reads in one voice
    "Speech": "النُطق",
    "Keyboard": "لوحة المفاتيح",
    "General": "عام",
    "Braille": "الخط البارز Braille",
    "Mouse": "الفأرة",
    "Review Cursor": "مؤشّر الاستعراض",
    "Object Presentation": "عرض الكائن",
    "Browse Mode": "نمط التصفح",
    "Document Formatting": "تنسيق المستند",
    "Audio": "الصوت",
    "Touch Interaction": "التفاعل باللمس",
    "Advanced": "متقدم",
    "Add-on Store": "مستودع الإضافات",
    "The settings snapshot is not valid": "لقطة الإعدادات غير صالحة",
    "Not every setting was returned: ": "لم تُرجع كل الإعدادات: ",
    "Install failed, see the diagnostic report": "فشل التنصيب، انظر تقرير التشخيص",

    # ---- the reader itself (reader.py)
    "Not tried": "لم يُجرَّب",
    "NVDA log is running": "لوج NVDA شغال",
    "Language: ": "الترجمة: ",
    "Engine: ": "المحرك: ",
    "none": "مفيش",
    "Speech: ": "الكلام: ",
    "Failed: ": "فشل: ",
    "The reading list is not valid": "قائمة القراءة غير صالحة",
    "There is nothing to read": "لا يوجد ما يُقرأ",
    "The screen reader has not started yet": "قارئ الشاشة لم يُقلع بعد",
}

_PLACEHOLDER = re.compile(r"%[sd]")


def set_locale(language):
    """Set the language the port's own messages are written in.

    @param language: a language code such as "en" or "ar"; anything else falls back to English.
    """
    global _current
    text = str(language or "").strip().lower()
    _current = text or "en"
    return _current


def current():
    return _current


def is_arabic():
    return _current.startswith("ar")


def _p(text, *args):
    """Translate one message into the current language, then fill its placeholders.

    The English text is the message itself, so a call site always reads as the sentence a user
    will hear in English; the Arabic comes from the table above.
    """
    message = text
    if is_arabic():
        message = _ARABIC.get(text, text)
    if args:
        try:
            return message % args
        except Exception:
            return message
    return message


def translate(text, *args):
    """The same thing as _p, under the name used where the intent should be explicit."""
    return _p(text, *args)
