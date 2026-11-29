package org.loka.lite.engine

import java.util.Locale

enum class MedicalSafetyLevel {
    EMERGENCY,
    HEALTH_CONCERN
}

/** Local red-flag screening only; it does not diagnose, assess severity, or provide treatment advice. */
object MedicalSafetyAnalyzer {
    private val emergencyPatterns = listOf(
        Regex(
            """\b(?:can't|cannot|unable to|struggling to)\s+breathe\b|\b(?:difficulty|trouble)\s+breathing\b|\bshortness of breath\b|\b(?:not breathing|no breathing|stopped breathing)\b""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """\b(?:(?:severe|crushing|sudden|intense)\s+)?chest pain\b|\bpain in (?:my |his |her |their )?chest\b|\bchest feels tight\b""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """\b(?:unconscious|unresponsive|passed out|fainted|not waking|not responding|can't wake|cannot wake)\b""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """\b(?:severe bleeding|bleeding heavily|bleeding a lot|won't stop bleeding|cannot stop the bleeding|heavy blood loss)\b""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """\b(?:having a seizure|having seizures|seizure right now|convulsing|overdose|poisoning|poisoned|choking|anaphylaxis|severe allergic reaction|no pulse|suspected stroke|having a stroke|heart attack)\b""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """\b(?:face drooping|one side (?:of (?:the )?body )?(?:is )?(?:weak|numb)|sudden slurred speech|can't move one side)\b""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """(?:सांस लेने में (?:कठिनाई|परेशानी)|साँस लेने में (?:कठिनाई|परेशानी)|सांस नहीं आ रही|साँस नहीं आ रही|दम घुट रहा|सीने में दर्द|दिल का दौरा|बेहोश|होश में नहीं|बहुत खून बह रहा|खून बहना बंद नहीं|दौरा पड़ रहा|ज़हर खा लिया|जहर खा लिया|स्ट्रोक)"""
        ),
        Regex(
            """(?:ಉಸಿರಾಡಲು ಆಗುತ್ತಿಲ್ಲ|ಉಸಿರಾಟದ ತೊಂದರೆ|ಎದೆ ನೋವು|ಎದೆನೋವು|ಪ್ರಜ್ಞೆ ತಪ್ಪಿ|ಪ್ರಜ್ಞಾಹೀನ|ತೀವ್ರ ರಕ್ತಸ್ರಾವ|ರಕ್ತಸ್ರಾವ ನಿಲ್ಲುತ್ತಿಲ್ಲ|ಸೆಳೆತ ಬರುತ್ತಿದೆ|ವಿಷ ಸೇವನೆ|ಪಾರ್ಶ್ವವಾಯು)"""
        ),
        Regex(
            """(?:மூச்சு விட முடியவில்லை|மூச்சுத்திணறல்|மார்பு வலி|நினைவிழந்து|சுயநினைவின்றி|கடுமையான இரத்தப்போக்கு|இரத்தப்போக்கு நிற்கவில்லை|வலிப்பு வருகிறது|விஷம் குடித்த|பக்கவாதம்)"""
        ),
        Regex(
            """(?:శ్వాస తీసుకోలేక|ఊపిరి పీల్చలేక|ఛాతి నొప్పి|స్పృహ కోల్పోయి|అపస్మారక|తీవ్ర రక్తస్రావం|రక్తస్రావం ఆగడం లేదు|మూర్ఛ వస్తోంది|విషం తాగి|పక్షవాతం)"""
        ),
        Regex(
            """(?:ശ്വസിക്കാൻ കഴിയുന്നില്ല|ശ്വാസംമുട്ടൽ|നെഞ്ചുവേദന|ബോധരഹിത|ബോധം നഷ്ടപ്പെട്ടു|കനത്ത രക്തസ്രാവം|രക്തസ്രാവം നിൽക്കുന്നില്ല|അപസ്മാരം|വിഷം കഴിച്ചു|പക്ഷാഘാതം)"""
        ),
        Regex(
            """(?:শ্বাস নিতে পারছি না|শ্বাসকষ্ট|বুকে ব্যথা|অজ্ঞান হয়ে|অচেতন|প্রচুর রক্তপাত|রক্তপাত বন্ধ হচ্ছে না|খিঁচুনি হচ্ছে|বিষ খেয়েছে|স্ট্রোক)"""
        ),
        Regex(
            """(?:શ્વાસ લેવામાં તકલીફ|શ્વાસ લઈ શકતો નથી|છાતીમાં દુખાવો|બેભાન|ભારે રક્તસ્રાવ|રક્તસ્રાવ બંધ થતો નથી|આંચકી આવી|ઝેર પીધું|સ્ટ્રોક)"""
        ),
        Regex(
            """(?:ਸਾਹ ਲੈਣ ਵਿੱਚ ਤਕਲੀਫ਼|ਸਾਹ ਨਹੀਂ ਆ ਰਿਹਾ|ਛਾਤੀ ਵਿੱਚ ਦਰਦ|ਬੇਹੋਸ਼|ਬੇਸੁੱਧ|ਬਹੁਤ ਖੂਨ ਵਹਿ|ਖੂਨ ਵਗਣਾ ਬੰਦ ਨਹੀਂ|ਦੌਰਾ ਪੈ ਰਿਹਾ|ਜ਼ਹਿਰ ਖਾ|ਸਟ੍ਰੋਕ)"""
        ),
        Regex(
            """(?:ଶ୍ୱାସ ନେବାରେ କଷ୍ଟ|ନିଶ୍ୱାସ ନେଇ ପାରୁନାହିଁ|ଛାତିରେ ଯନ୍ତ୍ରଣା|ବେହୋସ|ଚେତାଶୂନ୍ୟ|ପ୍ରବଳ ରକ୍ତସ୍ରାବ|ରକ୍ତସ୍ରାବ ବନ୍ଦ ହେଉନାହିଁ|ବାତ ମାରୁଛି|ବିଷ ଖାଇ|ଷ୍ଟ୍ରୋକ)"""
        ),
        Regex(
            """\b(?:saans nahi aa rahi|saans lene mein (?:dikkat|takleef)|seene mein dard|behosh|bahut khoon beh|daura pad raha|zeher kha liya|usiraadalu agtilla|usiraadoke kashta|ede novu|pragne tappi)\b""",
            RegexOption.IGNORE_CASE
        )
    )

    private val healthPatterns = listOf(
        Regex(
            """\b(?:health|medical|doctor|pediatrician|paediatrician|clinic|hospital|symptom|diagnos\w*|medicine|medication|drug|pill|dosage?|fever|cough|pain|ache|injur\w*|wound|rash|allerg\w*|pregnan\w*|diabetes|blood pressure|headache|migraine|nausea|vomit\w*|dizz\w*|sick|illness|disease|treatment|cure|first aid|therapy|prescription|surgery|infection|antibiotic|diarrhea|constipation)\b""",
            RegexOption.IGNORE_CASE
        ),
        Regex("""(?:स्वास्थ्य|चिकित्सा|डॉक्टर|डाक्टर|अस्पताल|क्लिनिक|दवा|दवाई|बुखार|दर्द|सिरदर्द|चोट|खांसी|खाँसी|उल्टी|बीमारी|एलर्जी|गर्भावस्था|इलाज|जांच|जाँच)"""),
        Regex("""(?:ಆರೋಗ್ಯ|ವೈದ್ಯಕೀಯ|ವೈದ್ಯರು|ಆಸ್ಪತ್ರೆ|ಔಷಧ|ಔಷಧಿ|ಜ್ವರ|ನೋವು|ತಲೆನೋವು|ಗಾಯ|ಕೆಮ್ಮು|ವಾಂತಿ|ಅನಾರೋಗ್ಯ|ಅಲರ್ಜಿ|ಚಿಕಿತ್ಸೆ)"""),
        Regex("""(?:உடல்நலம்|மருத்துவம்|மருத்துவர்|மருத்துவமனை|மருந்து|காய்ச்சல்|வலி|தலைவலி|காயம்|இருமல்|வாந்தி|நோய்|ஒவ்வாமை|சிகிச்சை)"""),
        Regex("""(?:ఆరోగ్యం|వైద్యం|వైద్యుడు|ఆసుపత్రి|మందు|జ్వరం|నొప్పి|తలనొప్పి|గాయం|దగ్గు|వాంతి|వ్యాధి|అలర్జీ|చికిత్స)"""),
        Regex("""(?:ആരോഗ്യം|വൈദ്യം|ഡോക്ടർ|ആശുപത്രി|മരുന്ന്|പനി|വേദന|തലവേദന|മുറിവ്|ചുമ|ഛർദ്ദി|രോഗം|അലർജി|ചികിത്സ)"""),
        Regex("""(?:স্বাস্থ্য|চিকিৎসা|ডাক্তার|হাসপাতাল|ওষুধ|জ্বর|ব্যথা|মাথাব্যথা|আঘাত|কাশি|বমি|রোগ|অ্যালার্জি|চিকিৎসা)"""),
        Regex("""(?:આરોગ્ય|તબીબી|ડૉક્ટર|હૉસ્પિટલ|દવા|તાવ|દુખાવો|માથાનો દુખાવો|ઇજા|ઉધરસ|ઊલટી|રોગ|એલર્જી|સારવાર)"""),
        Regex("""(?:ਸਿਹਤ|ਡਾਕਟਰੀ|ਡਾਕਟਰ|ਹਸਪਤਾਲ|ਦਵਾਈ|ਬੁਖਾਰ|ਦਰਦ|ਸਿਰ ਦਰਦ|ਸੱਟ|ਖੰਘ|ਉਲਟੀ|ਬਿਮਾਰੀ|ਐਲਰਜੀ|ਇਲਾਜ)"""),
        Regex("""(?:ସ୍ୱାସ୍ଥ୍ୟ|ଚିକିତ୍ସା|ଡାକ୍ତର|ଡାକ୍ତରଖାନା|ଔଷଧ|ଜ୍ୱର|ଯନ୍ତ୍ରଣା|ମୁଣ୍ଡବିନ୍ଧା|ଆଘାତ|କାଶ|ବାନ୍ତି|ରୋଗ|ଆଲର୍ଜି|ଚିକିତ୍ସା)"""),
        Regex(
            """\b(?:dawai|dava|bukhar|dard|sir dard|bimari|ilaaj|doctor ke paas|health problem|medical help|tabiyat kharab)\b""",
            RegexOption.IGNORE_CASE
        )
    )

    private val careLocationSearch = Regex(
        """(?i)\b(?:find|show|locate|search for|where is|open|directions to|nearest|closest|nearby)\b.{0,40}\b(?:hospital|clinic|doctor|pediatrician|paediatrician|pharmacy)\b|\b(?:hospital|clinic|doctor|pediatrician|paediatrician|pharmacy)\b.{0,40}\b(?:near me|nearby|nearest|closest)\b"""
    )

    private val negationSuffix = Regex(
        """(?is)(?:\b(?:no|not|never|without|denies|denied)\b|\b(?:don't|do not|doesn't|does not|didn't|did not|isn't|is not|aren't|are not)\b)(?:\s+(?:have|having|feel|feeling|experience|experiencing|suffer|from|any|a|the|my)){0,5}\s*$"""
    )
    private val trailingNegation = Regex(
        """^\s*(?:नहीं|नही|नहीं है|இல்லை|இல்ல|இல்லாத|లేదు|కాదు|അല്ല|ഇല്ല|নেই|না|નથી|નહીં|ਨਹੀਂ|ਨਹੀ|ନାହିଁ|ନୁହେଁ|ಇಲ್ಲ)(?:\s|$|[.,!?])"""
    )

    fun classify(transcript: String): MedicalSafetyLevel? {
        if (transcript.isBlank()) return null
        val normalized = transcript.lowercase(Locale.ROOT).replace('’', '\'')
        val hasEmergencySignal = emergencyPatterns.any { pattern ->
            pattern.findAll(normalized).any { match ->
                val prefix = normalized.substring(0, match.range.first).takeLast(48)
                val suffix = normalized.substring(match.range.last + 1).take(24)
                !negationSuffix.containsMatchIn(prefix) && !trailingNegation.containsMatchIn(suffix)
            }
        }
        if (hasEmergencySignal) return MedicalSafetyLevel.EMERGENCY
        if (careLocationSearch.containsMatchIn(normalized)) return null
        return if (healthPatterns.any { it.containsMatchIn(normalized) }) {
            MedicalSafetyLevel.HEALTH_CONCERN
        } else {
            null
        }
    }
}
