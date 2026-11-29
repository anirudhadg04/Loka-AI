package org.loka.lite.speech

data class SnakeGameCopy(
    val score: String,
    val personalBest: String,
    val pause: String,
    val restart: String,
    val gameOver: String,
    val moveHint: String,
    val tapToPlay: String,
    val opened: String
)

object SnakeGameStrings {
    fun forLanguage(language: AssistantLanguage): SnakeGameCopy = when (language) {
        AssistantLanguage.ENGLISH -> SnakeGameCopy(
            "Score", "Personal best", "Pause", "Restart", "Game over",
            "Swipe or use the arrows to move.", "Tap Play to start.", "Opening Snake game."
        )
        AssistantLanguage.HINDI -> SnakeGameCopy(
            "स्कोर", "सर्वश्रेष्ठ स्कोर", "रोकें", "फिर शुरू करें", "खेल समाप्त",
            "चलाने के लिए स्वाइप करें या तीर दबाएँ।", "शुरू करने के लिए चलाएँ दबाएँ।", "स्नेक गेम खोला जा रहा है।"
        )
        AssistantLanguage.KANNADA -> SnakeGameCopy(
            "ಸ್ಕೋರ್", "ವೈಯಕ್ತಿಕ ಅತ್ಯುತ್ತಮ", "ವಿರಾಮ", "ಮತ್ತೆ ಪ್ರಾರಂಭಿಸಿ", "ಆಟ ಮುಗಿದಿದೆ",
            "ಚಲಿಸಲು ಸ್ವೈಪ್ ಮಾಡಿ ಅಥವಾ ಬಾಣಗಳನ್ನು ಬಳಸಿ.", "ಆರಂಭಿಸಲು ಪ್ಲೇ ಒತ್ತಿ.", "ಸ್ನೇಕ್ ಆಟ ತೆರೆಯಲಾಗುತ್ತಿದೆ."
        )
        AssistantLanguage.TAMIL -> SnakeGameCopy(
            "மதிப்பெண்", "சிறந்த மதிப்பெண்", "இடைநிறுத்து", "மீண்டும் தொடங்கு", "விளையாட்டு முடிந்தது",
            "நகர ஸ்வைப் செய்யவும் அல்லது அம்புகளைப் பயன்படுத்தவும்.", "தொடங்க இயக்கு என்பதைத் தட்டவும்.", "ஸ்நேக் விளையாட்டு திறக்கப்படுகிறது."
        )
        AssistantLanguage.TELUGU -> SnakeGameCopy(
            "స్కోర్", "వ్యక్తిగత ఉత్తమం", "విరామం", "మళ్లీ ప్రారంభించండి", "ఆట ముగిసింది",
            "కదలడానికి స్వైప్ చేయండి లేదా బాణాలను ఉపయోగించండి.", "ప్రారంభించడానికి ప్లే నొక్కండి.", "స్నేక్ గేమ్ తెరవబడుతోంది."
        )
        AssistantLanguage.MALAYALAM -> SnakeGameCopy(
            "സ്കോർ", "മികച്ച സ്കോർ", "താൽക്കാലികമായി നിർത്തുക", "വീണ്ടും തുടങ്ങുക", "കളി കഴിഞ്ഞു",
            "നീങ്ങാൻ സ്വൈപ്പ് ചെയ്യുക അല്ലെങ്കിൽ അമ്പുകൾ ഉപയോഗിക്കുക.", "തുടങ്ങാൻ പ്ലേ അമർത്തുക.", "സ്നേക്ക് ഗെയിം തുറക്കുന്നു."
        )
        AssistantLanguage.MARATHI -> SnakeGameCopy(
            "स्कोअर", "वैयक्तिक सर्वोत्तम", "थांबवा", "पुन्हा सुरू करा", "खेळ संपला",
            "हलवण्यासाठी स्वाइप करा किंवा बाण वापरा.", "सुरू करण्यासाठी प्ले दाबा.", "स्नेक गेम उघडत आहे."
        )
        AssistantLanguage.BENGALI -> SnakeGameCopy(
            "স্কোর", "সর্বোচ্চ স্কোর", "বিরতি", "আবার শুরু করুন", "খেলা শেষ",
            "চালাতে সোয়াইপ করুন বা তীরচিহ্ন ব্যবহার করুন।", "শুরু করতে চালান চাপুন।", "স্নেক গেম খোলা হচ্ছে।"
        )
        AssistantLanguage.GUJARATI -> SnakeGameCopy(
            "સ્કોર", "વ્યક્તિગત શ્રેષ્ઠ", "વિરામ", "ફરી શરૂ કરો", "રમત પૂરી",
            "ચાલવા માટે સ્વાઇપ કરો અથવા તીરનો ઉપયોગ કરો.", "શરૂ કરવા ચલાવો દબાવો.", "સ્નેક ગેમ ખોલાઈ રહી છે."
        )
        AssistantLanguage.PUNJABI -> SnakeGameCopy(
            "ਸਕੋਰ", "ਨਿੱਜੀ ਸਭ ਤੋਂ ਵਧੀਆ", "ਰੋਕੋ", "ਮੁੜ ਸ਼ੁਰੂ ਕਰੋ", "ਖੇਡ ਖਤਮ",
            "ਚਲਾਉਣ ਲਈ ਸਵਾਈਪ ਕਰੋ ਜਾਂ ਤੀਰ ਵਰਤੋ।", "ਸ਼ੁਰੂ ਕਰਨ ਲਈ ਚਲਾਓ ਦਬਾਓ।", "ਸਨੇਕ ਗੇਮ ਖੋਲ੍ਹੀ ਜਾ ਰਹੀ ਹੈ।"
        )
        AssistantLanguage.ODIA -> SnakeGameCopy(
            "ସ୍କୋର", "ସର୍ବୋତ୍ତମ ସ୍କୋର", "ବିରତି", "ପୁଣି ଆରମ୍ଭ କରନ୍ତୁ", "ଖେଳ ଶେଷ",
            "ଚଳାଇବାକୁ ସ୍ୱାଇପ୍ କରନ୍ତୁ କିମ୍ବା ତୀର ବ୍ୟବହାର କରନ୍ତୁ।", "ଆରମ୍ଭ କରିବାକୁ ଚଲାନ୍ତୁ ଦବାନ୍ତୁ।", "ସ୍ନେକ୍ ଗେମ୍ ଖୋଲୁଛି।"
        )
    }
}
