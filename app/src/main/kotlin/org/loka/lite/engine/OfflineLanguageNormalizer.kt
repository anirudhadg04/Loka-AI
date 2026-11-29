package org.loka.lite.engine

import org.loka.lite.speech.AssistantLanguage
import java.util.concurrent.ConcurrentHashMap

/**
 * Normalizes common task phrases into the deterministic parser's English grammar.
 * User-provided note text, names, and place names remain in their original language.
 */
object OfflineLanguageNormalizer {

    private enum class Group {
        NOTE,
        REMINDER,
        OPEN_APP,
        DELETE,
        NEWS,
        MAPS_LEAD,
        MAPS_CATEGORY,
        DATE_TIME_QUERY,
        DATE_TIME_WORD,
        SAFETY
    }

    private data class Lexicon(val groups: Map<Group, List<Pair<String, String>>>)
    private val phraseRegexCache = ConcurrentHashMap<String, Regex>()

    private fun lexicon(vararg groups: Pair<Group, List<Pair<String, String>>>) =
        Lexicon(groups.toMap())

    private val lexicons = mapOf(
        AssistantLanguage.HINDI to lexicon(
            Group.NOTE to listOf("नोट लिखो" to "note", "नोट लिखें" to "note", "लिखकर रखो" to "note", "याद रखो" to "note", "नोट" to "note"),
            Group.REMINDER to listOf("रिमाइंडर सेट करो" to "reminder", "रिमाइंडर लगाओ" to "reminder", "याद दिला दो" to "reminder", "याद दिलाना" to "reminder", "रिमाइंडर" to "reminder"),
            Group.OPEN_APP to listOf("खोलो" to "open", "खोलें" to "open", "चालू करो" to "open", "चालू करें" to "open"),
            Group.DELETE to listOf("हटा दो" to "delete", "हटाओ" to "delete", "मिटा दो" to "delete", "मिटाओ" to "delete", "डिलीट करो" to "delete", "डिलीट करें" to "delete", "नोट्स" to "notes"),
            Group.NEWS to listOf("खबरें" to "news", "खबर" to "news", "समाचार" to "news"),
            Group.MAPS_LEAD to listOf("ढूंढो" to "find", "ढूँढो" to "find", "खोजो" to "find", "खोजें" to "find", "पास में" to "nearby", "मेरे पास" to "near me", "निकटतम" to "nearest"),
            Group.MAPS_CATEGORY to listOf("अस्पताल" to "hospital", "क्लिनिक" to "clinic", "डॉक्टर" to "doctor", "बाल रोग विशेषज्ञ" to "pediatrician", "फार्मेसी" to "pharmacy", "दंत चिकित्सक" to "dentist", "पार्क" to "park", "रेस्तरां" to "restaurant", "रेस्टोरेंट" to "restaurant", "कैफे" to "cafe", "संग्रहालय" to "museum", "चिड़ियाघर" to "zoo", "घूमने की जगहें" to "fun places"),
            Group.DATE_TIME_QUERY to listOf("अभी समय क्या है" to "what time is it", "समय क्या है" to "what time is it", "आज की तारीख" to "today's date", "आज कौन सा दिन है" to "what day is today"),
            Group.DATE_TIME_WORD to listOf("परसों" to "day after tomorrow", "आज" to "today", "कल" to "tomorrow", "सुबह" to "morning", "दोपहर" to "afternoon", "शाम" to "evening", "रात" to "night", "मिनट" to "minutes", "घंटे" to "hours", "दिन" to "days", "हफ्ते" to "weeks", "महीने" to "months", "साल" to "years", "समय" to "time", "तारीख" to "date", "में" to "in", "बाद में" to "later", "के बाद" to "after", "से पहले" to "before", "पहले" to "ago"),
            Group.SAFETY to listOf("क्या होगा अगर" to "what if", "अगर किसी को" to "if someone", "लक्षण क्या हैं" to "what are the symptoms", "लक्षण" to "symptoms", "कारण" to "causes", "के बारे में बताएं" to "tell me about", "इतिहास" to "history", "पहले" to "previously", "अस्पताल" to "hospital", "डॉक्टर" to "doctor", "दवा" to "medicine", "बुखार" to "fever", "दर्द" to "pain")
        ),
        AssistantLanguage.BENGALI to lexicon(
            Group.NOTE to listOf("নোট লিখুন" to "note", "নোট লেখো" to "note", "লিখে রাখুন" to "note", "মনে রাখুন" to "note", "নোট" to "note"),
            Group.REMINDER to listOf("রিমাইন্ডার সেট করুন" to "reminder", "মনে করিয়ে দিন" to "reminder", "রিমাইন্ডার দিন" to "reminder", "রিমাইন্ডার" to "reminder"),
            Group.OPEN_APP to listOf("খুলুন" to "open", "খোলো" to "open", "চালু করুন" to "open"),
            Group.DELETE to listOf("মুছে ফেলুন" to "delete", "মুছুন" to "delete", "মুছে দাও" to "delete", "নোটগুলো" to "notes", "নোট" to "notes"),
            Group.NEWS to listOf("খবর" to "news", "সংবাদ" to "news"),
            Group.MAPS_LEAD to listOf("খুঁজুন" to "find", "খোঁজ করুন" to "find", "কাছাকাছি" to "nearby", "আমার কাছে" to "near me", "নিকটতম" to "nearest"),
            Group.MAPS_CATEGORY to listOf("হাসপাতাল" to "hospital", "ক্লিনিক" to "clinic", "ডাক্তার" to "doctor", "শিশু বিশেষজ্ঞ" to "pediatrician", "ফার্মেসি" to "pharmacy", "দাঁতের ডাক্তার" to "dentist", "পার্ক" to "park", "রেস্তোরাঁ" to "restaurant", "ক্যাফে" to "cafe", "জাদুঘর" to "museum", "চিড়িয়াখানা" to "zoo", "ঘোরার জায়গা" to "fun places"),
            Group.DATE_TIME_QUERY to listOf("এখন সময় কত" to "what time is it", "সময় কত" to "what time is it", "আজকের তারিখ" to "today's date", "আজ কী বার" to "what day is today"),
            Group.DATE_TIME_WORD to listOf("আগামী পরশু" to "day after tomorrow", "পরশু" to "day after tomorrow", "আজ" to "today", "আগামীকাল" to "tomorrow", "কাল" to "tomorrow", "গতকাল" to "yesterday", "সকাল" to "morning", "দুপুর" to "afternoon", "সন্ধ্যা" to "evening", "রাত" to "night", "মিনিট" to "minutes", "ঘণ্টা" to "hours", "দিন" to "days", "সপ্তাহ" to "weeks", "মাস" to "months", "বছর" to "years", "সময়" to "time", "তারিখ" to "date", "এর মধ্যে" to "in", "এখন থেকে" to "from now", "পরে" to "later", "আগে" to "before"),
            Group.SAFETY to listOf("যদি কারও" to "if someone", "কী হবে যদি" to "what if", "উপসর্গ কী" to "what are the symptoms", "উপসর্গ" to "symptoms", "কারণ" to "causes", "সম্পর্কে বলুন" to "tell me about", "ইতিহাস" to "history", "আগে" to "previously", "হাসপাতাল" to "hospital", "ডাক্তার" to "doctor", "ওষুধ" to "medicine", "জ্বর" to "fever", "ব্যথা" to "pain")
        ),
        AssistantLanguage.GUJARATI to lexicon(
            Group.NOTE to listOf("નોંધ લખો" to "note", "નોંધ કરો" to "note", "લખી રાખો" to "note", "યાદ રાખો" to "note", "નોંધ" to "note"),
            Group.REMINDER to listOf("રિમાઇન્ડર સેટ કરો" to "reminder", "યાદ અપાવો" to "reminder", "યાદ કરાવો" to "reminder", "રિમાઇન્ડર" to "reminder"),
            Group.OPEN_APP to listOf("ખોલો" to "open", "ચાલુ કરો" to "open"),
            Group.DELETE to listOf("કાઢી નાખો" to "delete", "દૂર કરો" to "delete", "મિટાવો" to "delete", "નોંધો" to "notes", "નોંધ" to "notes"),
            Group.NEWS to listOf("સમાચાર" to "news", "ખબર" to "news"),
            Group.MAPS_LEAD to listOf("શોધો" to "find", "શોધી આપો" to "find", "નજીકમાં" to "nearby", "મારી નજીક" to "near me", "સૌથી નજીક" to "nearest"),
            Group.MAPS_CATEGORY to listOf("હૉસ્પિટલ" to "hospital", "હોસ્પિટલ" to "hospital", "ક્લિનિક" to "clinic", "ડૉક્ટર" to "doctor", "બાળરોગ નિષ્ણાત" to "pediatrician", "ફાર્મસી" to "pharmacy", "દંત ચિકિત્સક" to "dentist", "ઉદ્યાન" to "park", "રેસ્ટોરન્ટ" to "restaurant", "કાફે" to "cafe", "સંગ્રહાલય" to "museum", "પ્રાણી સંગ્રહાલય" to "zoo", "ફરવા માટેની જગ્યાઓ" to "fun places"),
            Group.DATE_TIME_QUERY to listOf("અત્યારે કેટલા વાગ્યા છે" to "what time is it", "હમણાં સમય કેટલો છે" to "what time is it", "આજની તારીખ" to "today's date", "આજે કયો દિવસ છે" to "what day is today"),
            Group.DATE_TIME_WORD to listOf("પરમદિવસે" to "day after tomorrow", "પરમદિવસ" to "day after tomorrow", "આજે" to "today", "કાલે" to "tomorrow", "ગઈકાલે" to "yesterday", "સવારે" to "morning", "બપોરે" to "afternoon", "સાંજે" to "evening", "રાત્રે" to "night", "મિનિટ" to "minutes", "કલાક" to "hours", "દિવસ" to "days", "અઠવાડિયા" to "weeks", "મહિના" to "months", "વર્ષ" to "years", "સમય" to "time", "તારીખ" to "date", "માં" to "in", "હવેથી" to "from now", "પછી" to "later", "પહેલાં" to "before"),
            Group.SAFETY to listOf("જો કોઈને" to "if someone", "જો આવું થાય તો" to "what if", "લક્ષણો શું છે" to "what are the symptoms", "લક્ષણો" to "symptoms", "કારણો" to "causes", "વિશે જણાવો" to "tell me about", "ઇતિહાસ" to "history", "પહેલાં" to "previously", "હૉસ્પિટલ" to "hospital", "ડૉક્ટર" to "doctor", "દવા" to "medicine", "તાવ" to "fever", "દુખાવો" to "pain")
        ),
        AssistantLanguage.KANNADA to lexicon(
            Group.NOTE to listOf("ನೋಟ್ ಬರೆಯಿರಿ" to "note", "ನೋಟ್ ಮಾಡಿ" to "note", "ಬರೆದುಕೊಡಿ" to "note", "ನೆನಪಿಟ್ಟುಕೊಳ್ಳಿ" to "note", "ನೋಟ್" to "note"),
            Group.REMINDER to listOf("ರಿಮೈಂಡರ್ ಸೆಟ್ ಮಾಡಿ" to "reminder", "ನೆನಪಿಸಿ" to "reminder", "ನೆನಪಿಸು" to "reminder", "ರಿಮೈಂಡರ್" to "reminder"),
            Group.OPEN_APP to listOf("ತೆರೆಯಿರಿ" to "open", "ತೆರೆಯು" to "open", "ಓಪನ್ ಮಾಡಿ" to "open", "ತೆಗಿ" to "open"),
            Group.DELETE to listOf("ಅಳಿಸಿ" to "delete", "ತೆಗೆದುಹಾಕಿ" to "delete", "ಡಿಲೀಟ್ ಮಾಡಿ" to "delete", "ನೋಟ್‌ಗಳನ್ನು" to "notes", "ನೋಟ್‌ಗಳು" to "notes"),
            Group.NEWS to listOf("ಸುದ್ದಿ" to "news", "ಸಮಾಚಾರ" to "news"),
            Group.MAPS_LEAD to listOf("ಹುಡುಕಿ" to "find", "ಹುಡುಕಿ ಕೊಡಿ" to "find", "ಹತ್ತಿರದಲ್ಲಿ" to "nearby", "ನನ್ನ ಹತ್ತಿರ" to "near me", "ಹತ್ತಿರದ" to "nearest"),
            Group.MAPS_CATEGORY to listOf("ಆಸ್ಪತ್ರೆ" to "hospital", "ಕ್ಲಿನಿಕ್" to "clinic", "ವೈದ್ಯರು" to "doctor", "ಮಕ್ಕಳ ವೈದ್ಯರು" to "pediatrician", "ಔಷಧಾಲಯ" to "pharmacy", "ದಂತವೈದ್ಯರು" to "dentist", "ಉದ್ಯಾನವನ" to "park", "ರೆಸ್ಟೋರೆಂಟ್" to "restaurant", "ಕೆಫೆ" to "cafe", "ವಸ್ತುಸಂಗ್ರಹಾಲಯ" to "museum", "ಮೃಗಾಲಯ" to "zoo", "ವಿಹಾರ ಸ್ಥಳಗಳು" to "fun places"),
            Group.DATE_TIME_QUERY to listOf("ಈಗ ಸಮಯ ಎಷ್ಟು" to "what time is it", "ಇವತ್ತಿನ ದಿನಾಂಕ" to "today's date", "ಇಂದು ಯಾವ ದಿನ" to "what day is today"),
            Group.DATE_TIME_WORD to listOf("ನಾಡಿದ್ದು" to "day after tomorrow", "ನಾಳೆ" to "tomorrow", "ಇಂದು" to "today", "ನಿನ್ನೆ" to "yesterday", "ಬೆಳಿಗ್ಗೆ" to "morning", "ಮಧ್ಯಾಹ್ನ" to "afternoon", "ಸಂಜೆ" to "evening", "ರಾತ್ರಿ" to "night", "ನಿಮಿಷ" to "minutes", "ಗಂಟೆ" to "hours", "ದಿನ" to "days", "ವಾರ" to "weeks", "ತಿಂಗಳು" to "months", "ವರ್ಷ" to "years", "ಸಮಯ" to "time", "ದಿನಾಂಕ" to "date", "ನಲ್ಲಿ" to "in", "ಇಂದಿನಿಂದ" to "from now", "ನಂತರ" to "later", "ಮೊದಲು" to "before"),
            Group.SAFETY to listOf("ಯಾರಿಗಾದರೂ" to "if someone", "ಏನಾಗುತ್ತದೆ" to "what if", "ಲಕ್ಷಣಗಳು ಯಾವುವು" to "what are the symptoms", "ಲಕ್ಷಣಗಳು" to "symptoms", "ಕಾರಣಗಳು" to "causes", "ಬಗ್ಗೆ ತಿಳಿಸಿ" to "tell me about", "ಇತಿಹಾಸ" to "history", "ಹಿಂದೆ" to "previously", "ಆಸ್ಪತ್ರೆ" to "hospital", "ವೈದ್ಯರು" to "doctor", "ಔಷಧಿ" to "medicine", "ಜ್ವರ" to "fever", "ನೋವು" to "pain")
        ),
        AssistantLanguage.MALAYALAM to lexicon(
            Group.NOTE to listOf("കുറിപ്പ് എഴുതൂ" to "note", "നോട്ട് എഴുതൂ" to "note", "എഴുതി വെക്കൂ" to "note", "ഓർത്തു വെക്കൂ" to "note", "കുറിപ്പ്" to "note"),
            Group.REMINDER to listOf("റിമൈൻഡർ സെറ്റ് ചെയ്യൂ" to "reminder", "ഓർമ്മിപ്പിക്കൂ" to "reminder", "ഓർമ്മിപ്പിക്കുക" to "reminder", "റിമൈൻഡർ" to "reminder"),
            Group.OPEN_APP to listOf("തുറക്കൂ" to "open", "തുറക്കുക" to "open"),
            Group.DELETE to listOf("നീക്കം ചെയ്യൂ" to "delete", "മായ്ക്കൂ" to "delete", "ഡിലീറ്റ് ചെയ്യൂ" to "delete", "കുറിപ്പുകൾ" to "notes", "കുറിപ്പ്" to "notes"),
            Group.NEWS to listOf("വാർത്തകൾ" to "news", "വാർത്ത" to "news"),
            Group.MAPS_LEAD to listOf("കണ്ടെത്തൂ" to "find", "തിരയൂ" to "find", "അടുത്ത്" to "nearby", "എന്റെ അടുത്ത്" to "near me", "ഏറ്റവും അടുത്ത" to "nearest"),
            Group.MAPS_CATEGORY to listOf("ആശുപത്രി" to "hospital", "ക്ലിനിക്" to "clinic", "ഡോക്ടർ" to "doctor", "ശിശുരോഗ വിദഗ്ധൻ" to "pediatrician", "ഫാർമസി" to "pharmacy", "ദന്തരോഗ വിദഗ്ധൻ" to "dentist", "പാർക്ക്" to "park", "റസ്റ്റോറന്റ്" to "restaurant", "കഫേ" to "cafe", "മ്യൂസിയം" to "museum", "മൃഗശാല" to "zoo", "വിനോദ സ്ഥലങ്ങൾ" to "fun places"),
            Group.DATE_TIME_QUERY to listOf("ഇപ്പോൾ സമയം എത്രയാണ്" to "what time is it", "ഇന്നത്തെ തീയതി" to "today's date", "ഇന്ന് ഏത് ദിവസമാണ്" to "what day is today"),
            Group.DATE_TIME_WORD to listOf("മറ്റന്നാൾ" to "day after tomorrow", "നാളെ" to "tomorrow", "ഇന്ന്" to "today", "ഇന്നലെ" to "yesterday", "രാവിലെ" to "morning", "ഉച്ചയ്ക്ക്" to "afternoon", "വൈകുന്നേരം" to "evening", "രാത്രി" to "night", "മിനിറ്റ്" to "minutes", "മണിക്കൂർ" to "hours", "ദിവസം" to "days", "ആഴ്ച" to "weeks", "മാസം" to "months", "വർഷം" to "years", "സമയം" to "time", "തീയതി" to "date", "ഇപ്പോൾ മുതൽ" to "from now", "ശേഷം" to "later", "മുമ്പ്" to "before"),
            Group.SAFETY to listOf("ആർക്കെങ്കിലും" to "if someone", "എന്ത് സംഭവിക്കും" to "what if", "ലക്ഷണങ്ങൾ എന്തൊക്കെയാണ്" to "what are the symptoms", "ലക്ഷണങ്ങൾ" to "symptoms", "കാരണങ്ങൾ" to "causes", "കുറിച്ച് പറയൂ" to "tell me about", "ചരിത്രം" to "history", "മുമ്പ്" to "previously", "ആശുപത്രി" to "hospital", "ഡോക്ടർ" to "doctor", "മരുന്ന്" to "medicine", "പനി" to "fever", "വേദന" to "pain")
        ),
        AssistantLanguage.MARATHI to lexicon(
            Group.NOTE to listOf("नोंद लिहा" to "note", "नोट लिहा" to "note", "लिहून ठेवा" to "note", "लक्षात ठेवा" to "note", "नोट" to "note"),
            Group.REMINDER to listOf("रिमाइंडर सेट करा" to "reminder", "आठवण करून द्या" to "reminder", "आठवण करून दे" to "reminder", "रिमाइंडर" to "reminder"),
            Group.OPEN_APP to listOf("उघडा" to "open", "उघड" to "open", "सुरू करा" to "open"),
            Group.DELETE to listOf("काढून टाका" to "delete", "हटवा" to "delete", "मिटवा" to "delete", "नोट्स" to "notes", "नोंदी" to "notes"),
            Group.NEWS to listOf("बातम्या" to "news", "बातमी" to "news"),
            Group.MAPS_LEAD to listOf("शोधा" to "find", "शोधून द्या" to "find", "जवळपास" to "nearby", "माझ्या जवळ" to "near me", "सर्वात जवळचे" to "nearest"),
            Group.MAPS_CATEGORY to listOf("रुग्णालय" to "hospital", "दवाखाना" to "clinic", "डॉक्टर" to "doctor", "बालरोगतज्ज्ञ" to "pediatrician", "औषधालय" to "pharmacy", "दंतवैद्य" to "dentist", "उद्यान" to "park", "रेस्टॉरंट" to "restaurant", "कॅफे" to "cafe", "संग्रहालय" to "museum", "प्राणीसंग्रहालय" to "zoo", "फिरण्याची ठिकाणे" to "fun places"),
            Group.DATE_TIME_QUERY to listOf("आत्ता किती वाजले आहेत" to "what time is it", "आजची तारीख" to "today's date", "आज कोणता वार आहे" to "what day is today"),
            Group.DATE_TIME_WORD to listOf("परवा" to "day after tomorrow", "आज" to "today", "उद्या" to "tomorrow", "काल" to "yesterday", "सकाळी" to "morning", "दुपारी" to "afternoon", "संध्याकाळी" to "evening", "रात्री" to "night", "मिनिटे" to "minutes", "तास" to "hours", "दिवस" to "days", "आठवडे" to "weeks", "महिने" to "months", "वर्षे" to "years", "वेळ" to "time", "तारीख" to "date", "मध्ये" to "in", "आतापासून" to "from now", "नंतर" to "later", "आधी" to "before"),
            Group.SAFETY to listOf("एखाद्याला" to "if someone", "काय होईल" to "what if", "लक्षणे कोणती" to "what are the symptoms", "लक्षणे" to "symptoms", "कारणे" to "causes", "बद्दल सांगा" to "tell me about", "इतिहास" to "history", "पूर्वी" to "previously", "रुग्णालय" to "hospital", "डॉक्टर" to "doctor", "औषध" to "medicine", "ताप" to "fever", "वेदना" to "pain")
        ),
        AssistantLanguage.ODIA to lexicon(
            Group.NOTE to listOf("ନୋଟ୍ ଲେଖନ୍ତୁ" to "note", "ନୋଟ ଲେଖ" to "note", "ଲେଖି ରଖନ୍ତୁ" to "note", "ମନେ ରଖନ୍ତୁ" to "note", "ନୋଟ୍" to "note"),
            Group.REMINDER to listOf("ରିମାଇଣ୍ଡର ସେଟ୍ କରନ୍ତୁ" to "reminder", "ମନେ ପକାଇ ଦିଅନ୍ତୁ" to "reminder", "ରିମାଇଣ୍ଡର" to "reminder"),
            Group.OPEN_APP to listOf("ଖୋଲନ୍ତୁ" to "open", "ଖୋଲ" to "open", "ଚାଲୁ କରନ୍ତୁ" to "open"),
            Group.DELETE to listOf("ହଟାନ୍ତୁ" to "delete", "ଲିଭାନ୍ତୁ" to "delete", "ଡିଲିଟ୍ କରନ୍ତୁ" to "delete", "ନୋଟ୍‌ଗୁଡ଼ିକ" to "notes", "ନୋଟ୍" to "notes"),
            Group.NEWS to listOf("ଖବର" to "news", "ସମ୍ବାଦ" to "news"),
            Group.MAPS_LEAD to listOf("ଖୋଜନ୍ତୁ" to "find", "ନିକଟରେ" to "nearby", "ମୋ ପାଖରେ" to "near me", "ନିକଟତମ" to "nearest"),
            Group.MAPS_CATEGORY to listOf("ଡାକ୍ତରଖାନା" to "hospital", "ହସ୍ପିଟାଲ" to "hospital", "କ୍ଲିନିକ୍" to "clinic", "ଡାକ୍ତର" to "doctor", "ଶିଶୁ ଡାକ୍ତର" to "pediatrician", "ଔଷଧ ଦୋକାନ" to "pharmacy", "ଦନ୍ତ ଚିକିତ୍ସକ" to "dentist", "ପାର୍କ" to "park", "ରେଷ୍ଟୁରାଣ୍ଟ" to "restaurant", "କାଫେ" to "cafe", "ସଂଗ୍ରହାଳୟ" to "museum", "ଚିଡ଼ିଆଖାନା" to "zoo", "ବୁଲିବା ସ୍ଥାନ" to "fun places"),
            Group.DATE_TIME_QUERY to listOf("ଏବେ ସମୟ କେତେ" to "what time is it", "ଆଜିର ତାରିଖ" to "today's date", "ଆଜି କେଉଁ ଦିନ" to "what day is today"),
            Group.DATE_TIME_WORD to listOf("ଆସନ୍ତା ପରଦିନ" to "day after tomorrow", "ପରଦିନ" to "day after tomorrow", "ଆଜି" to "today", "ଆସନ୍ତାକାଲି" to "tomorrow", "କାଲି" to "tomorrow", "ଗତକାଲି" to "yesterday", "ସକାଳେ" to "morning", "ମଧ୍ୟାହ୍ନରେ" to "afternoon", "ସନ୍ଧ୍ୟାରେ" to "evening", "ରାତିରେ" to "night", "ମିନିଟ୍" to "minutes", "ଘଣ୍ଟା" to "hours", "ଦିନ" to "days", "ସପ୍ତାହ" to "weeks", "ମାସ" to "months", "ବର୍ଷ" to "years", "ସମୟ" to "time", "ତାରିଖ" to "date", "ରେ" to "in", "ଏବେଠାରୁ" to "from now", "ପରେ" to "later", "ପୂର୍ବରୁ" to "before"),
            Group.SAFETY to listOf("କାହାରିକୁ" to "if someone", "କଣ ହେବ" to "what if", "ଲକ୍ଷଣ କଣ" to "what are the symptoms", "ଲକ୍ଷଣ" to "symptoms", "କାରଣ" to "causes", "ବିଷୟରେ କୁହନ୍ତୁ" to "tell me about", "ଇତିହାସ" to "history", "ପୂର୍ବରୁ" to "previously", "ଡାକ୍ତରଖାନା" to "hospital", "ଡାକ୍ତର" to "doctor", "ଔଷଧ" to "medicine", "ଜ୍ୱର" to "fever", "ଯନ୍ତ୍ରଣା" to "pain")
        ),
        AssistantLanguage.PUNJABI to lexicon(
            Group.NOTE to listOf("ਨੋਟ ਲਿਖੋ" to "note", "ਲਿਖ ਕੇ ਰੱਖੋ" to "note", "ਯਾਦ ਰੱਖੋ" to "note", "ਨੋਟ" to "note"),
            Group.REMINDER to listOf("ਰਿਮਾਈਂਡਰ ਸੈੱਟ ਕਰੋ" to "reminder", "ਯਾਦ ਕਰਵਾ ਦਿਓ" to "reminder", "ਯਾਦ ਦਿਵਾਓ" to "reminder", "ਰਿਮਾਈਂਡਰ" to "reminder"),
            Group.OPEN_APP to listOf("ਖੋਲ੍ਹੋ" to "open", "ਖੋਲੋ" to "open", "ਚਾਲੂ ਕਰੋ" to "open"),
            Group.DELETE to listOf("ਮਿਟਾ ਦਿਓ" to "delete", "ਮਿਟਾਓ" to "delete", "ਹਟਾ ਦਿਓ" to "delete", "ਨੋਟਸ" to "notes", "ਨੋਟਾਂ" to "notes"),
            Group.NEWS to listOf("ਖ਼ਬਰਾਂ" to "news", "ਖਬਰਾਂ" to "news", "ਸਮਾਚਾਰ" to "news"),
            Group.MAPS_LEAD to listOf("ਲੱਭੋ" to "find", "ਖੋਜੋ" to "find", "ਨੇੜੇ" to "nearby", "ਮੇਰੇ ਨੇੜੇ" to "near me", "ਸਭ ਤੋਂ ਨੇੜੇ" to "nearest"),
            Group.MAPS_CATEGORY to listOf("ਹਸਪਤਾਲ" to "hospital", "ਕਲੀਨਿਕ" to "clinic", "ਡਾਕਟਰ" to "doctor", "ਬੱਚਿਆਂ ਦਾ ਡਾਕਟਰ" to "pediatrician", "ਫਾਰਮੇਸੀ" to "pharmacy", "ਦੰਦਾਂ ਦਾ ਡਾਕਟਰ" to "dentist", "ਪਾਰਕ" to "park", "ਰੈਸਟੋਰੈਂਟ" to "restaurant", "ਕੈਫੇ" to "cafe", "ਅਜਾਇਬ ਘਰ" to "museum", "ਚਿੜੀਆਘਰ" to "zoo", "ਘੁੰਮਣ ਦੀਆਂ ਥਾਵਾਂ" to "fun places"),
            Group.DATE_TIME_QUERY to listOf("ਹੁਣ ਸਮਾਂ ਕੀ ਹੈ" to "what time is it", "ਅੱਜ ਦੀ ਤਾਰੀਖ" to "today's date", "ਅੱਜ ਕਿਹੜਾ ਦਿਨ ਹੈ" to "what day is today"),
            Group.DATE_TIME_WORD to listOf("ਪਰਸੋਂ" to "day after tomorrow", "ਅੱਜ" to "today", "ਕੱਲ੍ਹ" to "tomorrow", "ਕੱਲ" to "tomorrow", "ਬੀਤੇ ਕੱਲ੍ਹ" to "yesterday", "ਸਵੇਰੇ" to "morning", "ਦੁਪਹਿਰ" to "afternoon", "ਸ਼ਾਮ" to "evening", "ਰਾਤ" to "night", "ਮਿੰਟ" to "minutes", "ਘੰਟੇ" to "hours", "ਦਿਨ" to "days", "ਹਫ਼ਤੇ" to "weeks", "ਮਹੀਨੇ" to "months", "ਸਾਲ" to "years", "ਸਮਾਂ" to "time", "ਤਾਰੀਖ" to "date", "ਵਿੱਚ" to "in", "ਹੁਣ ਤੋਂ" to "from now", "ਬਾਅਦ" to "later", "ਪਹਿਲਾਂ" to "before"),
            Group.SAFETY to listOf("ਜੇ ਕਿਸੇ ਨੂੰ" to "if someone", "ਕੀ ਹੋਵੇਗਾ ਜੇ" to "what if", "ਲੱਛਣ ਕੀ ਹਨ" to "what are the symptoms", "ਲੱਛਣ" to "symptoms", "ਕਾਰਨ" to "causes", "ਬਾਰੇ ਦੱਸੋ" to "tell me about", "ਇਤਿਹਾਸ" to "history", "ਪਹਿਲਾਂ" to "previously", "ਹਸਪਤਾਲ" to "hospital", "ਡਾਕਟਰ" to "doctor", "ਦਵਾਈ" to "medicine", "ਬੁਖਾਰ" to "fever", "ਦਰਦ" to "pain")
        ),
        AssistantLanguage.TAMIL to lexicon(
            Group.NOTE to listOf("குறிப்பு எழுதுங்கள்" to "note", "குறிப்பு எழுது" to "note", "எழுதி வையுங்கள்" to "note", "நினைவில் வை" to "note", "குறிப்பு" to "note"),
            Group.REMINDER to listOf("நினைவூட்டல் அமை" to "reminder", "நினைவூட்டுங்கள்" to "reminder", "நினைவூட்டு" to "reminder", "நினைவூட்டல்" to "reminder"),
            Group.OPEN_APP to listOf("திறக்கவும்" to "open", "திற" to "open", "திறந்து விடு" to "open"),
            Group.DELETE to listOf("நீக்கி விடு" to "delete", "நீக்கவும்" to "delete", "அழி" to "delete", "குறிப்புகளை" to "notes", "குறிப்புகள்" to "notes"),
            Group.NEWS to listOf("செய்திகள்" to "news", "செய்தி" to "news"),
            Group.MAPS_LEAD to listOf("கண்டுபிடி" to "find", "தேடுங்கள்" to "find", "அருகில்" to "nearby", "எனக்கு அருகில்" to "near me", "அருகிலுள்ள" to "nearest"),
            Group.MAPS_CATEGORY to listOf("மருத்துவமனை" to "hospital", "மருத்துவ நிலையம்" to "clinic", "மருத்துவர்" to "doctor", "குழந்தை மருத்துவர்" to "pediatrician", "மருந்தகம்" to "pharmacy", "பல் மருத்துவர்" to "dentist", "பூங்கா" to "park", "உணவகம்" to "restaurant", "கஃபே" to "cafe", "அருங்காட்சியகம்" to "museum", "விலங்கியல் பூங்கா" to "zoo", "சுற்றுலா இடங்கள்" to "fun places"),
            Group.DATE_TIME_QUERY to listOf("இப்போது மணி என்ன" to "what time is it", "இன்றைய தேதி" to "today's date", "இன்று என்ன கிழமை" to "what day is today"),
            Group.DATE_TIME_WORD to listOf("நாளை மறுநாள்" to "day after tomorrow", "நாளை" to "tomorrow", "இன்று" to "today", "நேற்று" to "yesterday", "காலையில்" to "morning", "மதியம்" to "afternoon", "மாலையில்" to "evening", "இரவில்" to "night", "நிமிடம்" to "minutes", "மணி நேரம்" to "hours", "நாள்" to "days", "வாரம்" to "weeks", "மாதம்" to "months", "ஆண்டு" to "years", "நேரம்" to "time", "தேதி" to "date", "இல்" to "in", "இப்போதிலிருந்து" to "from now", "பிறகு" to "later", "முன்பு" to "before"),
            Group.SAFETY to listOf("யாருக்காவது" to "if someone", "என்ன ஆகும்" to "what if", "அறிகுறிகள் என்ன" to "what are the symptoms", "அறிகுறிகள்" to "symptoms", "காரணங்கள்" to "causes", "பற்றி சொல்லுங்கள்" to "tell me about", "வரலாறு" to "history", "முன்பு" to "previously", "மருத்துவமனை" to "hospital", "மருத்துவர்" to "doctor", "மருந்து" to "medicine", "காய்ச்சல்" to "fever", "வலி" to "pain")
        ),
        AssistantLanguage.TELUGU to lexicon(
            Group.NOTE to listOf("నోట్ రాయండి" to "note", "గమనిక రాయండి" to "note", "రాసి పెట్టండి" to "note", "గుర్తుంచుకోండి" to "note", "నోట్" to "note"),
            Group.REMINDER to listOf("రిమైండర్ సెట్ చేయండి" to "reminder", "గుర్తు చేయండి" to "reminder", "గుర్తు పెట్టండి" to "reminder", "రిమైండర్" to "reminder"),
            Group.OPEN_APP to listOf("తెరవండి" to "open", "తెరువు" to "open", "ప్రారంభించండి" to "open"),
            Group.DELETE to listOf("తొలగించండి" to "delete", "తీసివేయండి" to "delete", "డిలీట్ చేయండి" to "delete", "నోట్స్" to "notes", "నోట్లు" to "notes"),
            Group.NEWS to listOf("వార్తలు" to "news", "వార్త" to "news"),
            Group.MAPS_LEAD to listOf("కనుగొనండి" to "find", "వెతకండి" to "find", "దగ్గరలో" to "nearby", "నా దగ్గర" to "near me", "సమీపంలోని" to "nearest"),
            Group.MAPS_CATEGORY to listOf("ఆసుపత్రి" to "hospital", "క్లినిక్" to "clinic", "వైద్యుడు" to "doctor", "పిల్లల వైద్యుడు" to "pediatrician", "ఫార్మసీ" to "pharmacy", "దంత వైద్యుడు" to "dentist", "పార్క్" to "park", "రెస్టారెంట్" to "restaurant", "కేఫ్" to "cafe", "మ్యూజియం" to "museum", "జంతుప్రదర్శనశాల" to "zoo", "విహార ప్రదేశాలు" to "fun places"),
            Group.DATE_TIME_QUERY to listOf("ఇప్పుడు సమయం ఎంత" to "what time is it", "ఈరోజు తేదీ" to "today's date", "ఈరోజు ఏ రోజు" to "what day is today"),
            Group.DATE_TIME_WORD to listOf("ఎల్లుండి" to "day after tomorrow", "రేపు" to "tomorrow", "ఈరోజు" to "today", "నిన్న" to "yesterday", "ఉదయం" to "morning", "మధ్యాహ్నం" to "afternoon", "సాయంత్రం" to "evening", "రాత్రి" to "night", "నిమిషం" to "minutes", "గంట" to "hours", "రోజు" to "days", "వారం" to "weeks", "నెల" to "months", "సంవత్సరం" to "years", "సమయం" to "time", "తేదీ" to "date", "లో" to "in", "ఇప్పటి నుండి" to "from now", "తర్వాత" to "later", "ముందు" to "before"),
            Group.SAFETY to listOf("ఎవరికైనా" to "if someone", "ఏమవుతుంది" to "what if", "లక్షణాలు ఏమిటి" to "what are the symptoms", "లక్షణాలు" to "symptoms", "కారణాలు" to "causes", "గురించి చెప్పండి" to "tell me about", "చరిత్ర" to "history", "గతంలో" to "previously", "ఆసుపత్రి" to "hospital", "వైద్యుడు" to "doctor", "మందు" to "medicine", "జ్వరం" to "fever", "నొప్పి" to "pain")
        )
    )

    fun resolveLanguage(
        text: String,
        languageCode: String? = null,
        selectedLanguage: AssistantLanguage? = null
    ): AssistantLanguage? {
        val codeLanguage = AssistantLanguage.fromCode(languageCode)
        if (codeLanguage != null && codeLanguage != AssistantLanguage.ENGLISH) return codeLanguage

        val scriptLanguage = scriptLanguage(text, selectedLanguage)
        if (scriptLanguage != null) return scriptLanguage
        return codeLanguage ?: selectedLanguage
    }

    fun normalize(
        text: String,
        language: AssistantLanguage?,
        forSafety: Boolean = false
    ): String {
        if (text.isBlank() || language == null || language == AssistantLanguage.ENGLISH) return text
        val groups = lexicons[language]?.groups ?: return text
        val active = mutableSetOf<Group>()

        fun found(group: Group): Boolean = groups[group].orEmpty().any { containsPhrase(text, it.first) }
        if (found(Group.NOTE)) active += Group.NOTE
        if (found(Group.REMINDER)) active += Group.REMINDER
        if (found(Group.OPEN_APP)) active += Group.OPEN_APP
        if (found(Group.DELETE)) active += Group.DELETE
        if (found(Group.NEWS)) active += Group.NEWS
        val hasMapLead = found(Group.MAPS_LEAD)
        val hasMapCategory = found(Group.MAPS_CATEGORY)
        if (hasMapLead && hasMapCategory) {
            active += Group.MAPS_LEAD
            active += Group.MAPS_CATEGORY
        }
        val hasDateTimeQuery = found(Group.DATE_TIME_QUERY)
        val hasReminder = Group.REMINDER in active
        val hasNumericOffset = Regex("""\p{N}""").containsMatchIn(text) && found(Group.DATE_TIME_WORD)
        if (hasDateTimeQuery || hasReminder || hasNumericOffset) {
            active += Group.DATE_TIME_QUERY
            active += Group.DATE_TIME_WORD
        }
        if (forSafety) {
            active += Group.SAFETY
            if (hasMapLead && hasMapCategory) {
                active += Group.MAPS_LEAD
                active += Group.MAPS_CATEGORY
            }
        }

        var normalized = text
        val replacements = active.flatMap { groups[it].orEmpty() }
            .distinctBy { it.first }
            .sortedByDescending { it.first.length }
        replacements.forEach { (source, target) ->
            normalized = replacePhrase(normalized, source, target)
        }
        if (hasDateTimeQuery || hasReminder || hasNumericOffset) {
            normalized = normalized.map { char ->
                val digit = Character.digit(char, 10)
                if (digit >= 0) ('0'.code + digit).toChar() else char
            }.joinToString("")
        }
        return normalized.replace(Regex("""\s+"""), " ").trim()
    }

    fun containsForeignNativeScript(text: String, language: AssistantLanguage): Boolean {
        return text.any { char ->
            val script = scriptLanguage(char.toInt())
            script != null && !sameScriptFamily(language, script)
        }
    }

    private fun scriptLanguage(text: String, selectedLanguage: AssistantLanguage?): AssistantLanguage? {
        for (char in text) {
            val found = scriptLanguage(char.toInt()) ?: continue
            if (found == AssistantLanguage.HINDI) {
                return selectedLanguage?.takeIf {
                    it == AssistantLanguage.HINDI || it == AssistantLanguage.MARATHI
                } ?: AssistantLanguage.HINDI
            }
            return found
        }
        return null
    }

    private fun scriptLanguage(codePoint: Int): AssistantLanguage? = when (codePoint) {
        in 0x0900..0x097F -> AssistantLanguage.HINDI
        in 0x0980..0x09FF -> AssistantLanguage.BENGALI
        in 0x0A00..0x0A7F -> AssistantLanguage.PUNJABI
        in 0x0A80..0x0AFF -> AssistantLanguage.GUJARATI
        in 0x0B00..0x0B7F -> AssistantLanguage.ODIA
        in 0x0B80..0x0BFF -> AssistantLanguage.TAMIL
        in 0x0C00..0x0C7F -> AssistantLanguage.TELUGU
        in 0x0C80..0x0CFF -> AssistantLanguage.KANNADA
        in 0x0D00..0x0D7F -> AssistantLanguage.MALAYALAM
        else -> null
    }

    private fun sameScriptFamily(first: AssistantLanguage, second: AssistantLanguage): Boolean =
        first == second ||
            (first in setOf(AssistantLanguage.HINDI, AssistantLanguage.MARATHI) &&
                second in setOf(AssistantLanguage.HINDI, AssistantLanguage.MARATHI))

    private fun containsPhrase(text: String, phrase: String): Boolean =
        phraseRegex(phrase).containsMatchIn(text)

    private fun replacePhrase(text: String, phrase: String, replacement: String): String =
        phraseRegex(phrase).replace(text, replacement)

    private fun phraseRegex(phrase: String): Regex {
        return phraseRegexCache.computeIfAbsent(phrase) {
            val escaped = it.trim().split(Regex("""\s+"""))
                .joinToString("""\s+""") { word -> Regex.escape(word) }
            Regex("""(?<![\p{L}\p{M}\p{N}])$escaped(?![\p{L}\p{M}\p{N}])""")
        }
    }
}
