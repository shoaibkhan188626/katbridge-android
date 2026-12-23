package com.kat.bridge;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// v5.7.6: roman Hinglish -> Devanagari for the on-device Hindi Piper
// voice (hi_IN-priyamvada). The Hindi model phonemises Devanagari;
// feeding it roman Hinglish ("toast aa gaya hoga") sounds wrong, so
// instant read-aloud transliterates first. Common Hinglish words and
// English loanwords come from a dictionary; everything else goes
// through a phonetic syllable parser. Text that is already
// Devanagari passes through untouched.
public final class Hinglish {
    private Hinglish() {}

    private static final Map<String, String> DICT = new HashMap<>();
    static {
        String[][] d = {
            // pronouns / grammar
            {"main","मैं"},{"mein","में"},{"mai","मैं"},{"tum","तुम"},
            {"tumhe","तुम्हें"},{"tumhara","तुम्हारा"},{"tumhari","तुम्हारी"},
            {"mera","मेरा"},{"meri","मेरी"},{"mere","मेरे"},{"mujhe","मुझे"},
            {"mujhse","मुझसे"},{"hum","हम"},{"ham","हम"},{"aap","आप"},
            {"ye","ये"},{"yeh","यह"},{"yehi","यही"},{"wo","वो"},{"woh","वह"},
            {"wahi","वही"},{"iska","इसका"},{"iski","इसकी"},{"uska","उसका"},
            {"uski","उसकी"},{"kya","क्या"},{"kyun","क्यों"},{"kyu","क्यों"},
            {"kyunki","क्योंकि"},{"kaise","कैसे"},{"kaisa","कैसा"},
            {"kaisi","कैसी"},{"kab","कब"},{"kahan","कहाँ"},{"kaha","कहा"},
            {"kaun","कौन"},{"kitna","कितना"},{"kitni","कितनी"},
            {"hai","है"},{"hain","हैं"},{"ho","हो"},{"hoga","होगा"},
            {"hogi","होगी"},{"honge","होंगे"},{"tha","था"},{"thi","थी"},
            {"the","थे"},{"nahi","नहीं"},{"nahin","नहीं"},{"na","ना"},
            {"bhi","भी"},{"hi","ही"},{"toh","तो"},{"to","तो"},{"aur","और"},
            {"or","और"},{"lekin","लेकिन"},{"par","पर"},{"per","पर"},
            {"se","से"},{"ko","को"},{"ka","का"},{"ki","की"},{"ke","के"},
            {"ne","ने"},{"tak","तक"},{"bina","बिना"},{"liye","लिए"},
            {"saath","साथ"},{"sath","साथ"},{"baad","बाद"},{"pehle","पहले"},
            {"pahle","पहले"},{"ab","अब"},{"abhi","अभी"},{"phir","फिर"},
            {"fir","फिर"},{"jab","जब"},{"tab","तब"},{"agar","अगर"},
            {"warna","वरना"},{"shayad","शायद"},{"bilkul","बिल्कुल"},
            {"bahut","बहुत"},{"bohot","बहुत"},{"thoda","थोड़ा"},
            {"thodi","थोड़ी"},{"zyada","ज़्यादा"},{"jyada","ज़्यादा"},
            {"kam","कम"},{"sab","सब"},{"sabse","सबसे"},{"kuch","कुछ"},
            {"kuchh","कुछ"},{"koi","कोई"},{"kisi","किसी"},{"har","हर"},
            {"ek","एक"},{"do","दो"},{"teen","तीन"},{"char","चार"},
            {"paanch","पाँच"},{"das","दस"},{"pehla","पहला"},
            {"dusra","दूसरा"},{"doosra","दूसरा"},
            // common verbs
            {"kar","कर"},{"karo","करो"},{"karna","करना"},{"karke","करके"},
            {"kiya","किया"},{"karunga","करूँगा"},{"karungi","करूँगी"},
            {"raha","रहा"},{"rahi","रही"},{"rahe","रहे"},{"gaya","गया"},
            {"gayi","गयी"},{"gaye","गये"},{"aa","आ"},{"aaya","आया"},
            {"aayi","आयी"},{"aayega","आएगा"},{"ja","जा"},{"jao","जाओ"},
            {"jata","जाता"},{"jati","जाती"},{"de","दे"},{"do","दो"},
            {"diya","दिया"},{"dena","देना"},{"le","ले"},{"lo","लो"},
            {"liya","लिया"},{"lena","लेना"},{"bata","बता"},{"batao","बताओ"},
            {"bataya","बताया"},{"bolo","बोलो"},{"bola","बोला"},
            {"boli","बोली"},{"suno","सुनो"},{"suna","सुना"},{"dekho","देखो"},
            {"dekha","देखा"},{"dekh","देख"},{"samajh","समझ"},
            {"samjha","समझा"},{"chahiye","चाहिए"},{"chahta","चाहता"},
            {"chahti","चाहती"},{"sakta","सकता"},{"sakti","सकती"},
            {"sakte","सकते"},{"padega","पड़ेगा"},{"hota","होता"},
            {"hoti","होती"},{"hote","होते"},{"karta","करता"},
            {"karti","करती"},{"karte","करते"},{"lagta","लगता"},
            {"lagti","लगती"},{"laga","लगा"},{"lagi","लगी"},
            {"milega","मिलेगा"},{"mila","मिला"},{"mili","मिली"},
            {"bhejo","भेजो"},{"bheja","भेजा"},{"bhej","भेज"},
            {"ruk","रुक"},{"ruko","रुको"},{"chalo","चलो"},{"chala","चला"},
            {"khol","खोल"},{"kholo","खोलो"},{"khula","खुला"},
            {"band","बंद"},{"bana","बना"},{"banao","बनाओ"},
            {"banaya","बनाया"},{"ban","बन"},{"dikh","दिख"},
            {"dikha","दिखा"},{"dikhta","दिखता"},{"sunai","सुनाई"},
            {"khao","खाओ"},{"khana","खाना"},{"piyo","पियो"},
            {"so","सो"},{"soya","सोया"},{"utha","उठा"},{"utho","उठो"},
            {"baitha","बैठा"},{"baithe","बैठे"},{"aao","आओ"},
            {"jaana","जाना"},{"aana","आना"},{"rehna","रहना"},
            {"rakho","रखो"},{"rakha","रखा"},{"rakhi","रखी"},
            {"pakad","पकड़"},{"chhod","छोड़"},{"chhodo","छोड़ो"},
            {"bol","बोल"},{"sun","सुन"},{"padh","पढ़"},{"likh","लिख"},
            {"bhool","भूल"},{"yaad","याद"},{"dhyaan","ध्यान"},
            {"dhyan","ध्यान"},{"koshish","कोशिश"},{"intezaar","इंतज़ार"},
            {"intzaar","इंतज़ार"},
            // nouns / everyday
            {"baat","बात"},{"baatein","बातें"},{"kaam","काम"},
            {"din","दिन"},{"raat","रात"},{"subah","सुबह"},
            {"shaam","शाम"},{"aaj","आज"},{"kal","कल"},{"parso","परसों"},
            {"waqt","वक़्त"},{"time","टाइम"},{"ghanta","घंटा"},
            {"minute","मिनट"},{"second","सेकंड"},{"ghar","घर"},
            {"phone","फ़ोन"},{"mobile","मोबाइल"},{"app","ऐप"},
            {"message","मैसेज"},{"msg","मैसेज"},{"chat","चैट"},
            {"screen","स्क्रीन"},{"button","बटन"},{"keyboard","कीबोर्ड"},
            {"voice","वॉइस"},{"awaaz","आवाज़"},{"awaz","आवाज़"},
            {"sound","साउंड"},{"photo","फ़ोटो"},{"video","वीडियो"},
            {"file","फ़ाइल"},{"folder","फ़ोल्डर"},{"download","डाउनलोड"},
            {"install","इन्स्टॉल"},{"update","अपडेट"},{"toast","टोस्ट"},
            {"tap","टैप"},{"copy","कॉपी"},{"paste","पेस्ट"},
            {"click","क्लिक"},{"test","टेस्ट"},{"check","चेक"},
            {"fix","फ़िक्स"},{"bug","बग"},{"error","एरर"},
            {"setting","सेटिंग"},{"settings","सेटिंग्स"},
            {"toggle","टॉगल"},{"option","ऑप्शन"},{"list","लिस्ट"},
            {"mail","मेल"},{"email","ईमेल"},{"assignment","असाइनमेंट"},
            {"job","जॉब"},{"interview","इंटरव्यू"},{"company","कंपनी"},
            {"salary","सैलरी"},{"paise","पैसे"},{"paisa","पैसा"},
            {"rupee","रुपये"},{"rupaye","रुपये"},{"kharcha","खर्चा"},
            {"khana","खाना"},{"paani","पानी"},{"chai","चाय"},
            {"neend","नींद"},{"aankh","आँख"},{"haath","हाथ"},
            {"sir","सिर"},{"dard","दर्द"},{"tabiyat","तबीयत"},
            {"dawai","दवाई"},{"doctor","डॉक्टर"},{"amma","अम्मा"},
            {"abbu","अब्बू"},{"bhai","भाई"},{"behen","बहन"},
            {"dost","दोस्त"},{"naam","नाम"},{"jagah","जगह"},
            {"taraf","तरफ़"},{"andar","अंदर"},{"bahar","बाहर"},
            {"upar","ऊपर"},{"neeche","नीचे"},{"niche","नीचे"},
            {"samne","सामने"},{"saamne","सामने"},{"peeche","पीछे"},
            {"piche","पीछे"},{"paas","पास"},{"door","दूर"},
            {"right","राइट"},{"left","लेफ़्ट"},{"side","साइड"},
            // adjectives / misc
            {"acha","अच्छा"},{"accha","अच्छा"},{"achha","अच्छा"},
            {"acchi","अच्छी"},{"theek","ठीक"},{"thik","ठीक"},
            {"sahi","सही"},{"galat","ग़लत"},{"bura","बुरा"},
            {"bada","बड़ा"},{"badi","बड़ी"},{"chhota","छोटा"},
            {"chhoti","छोटी"},{"naya","नया"},{"nayi","नयी"},
            {"purana","पुराना"},{"purani","पुरानी"},{"tez","तेज़"},
            {"dheere","धीरे"},{"jaldi","जल्दी"},{"late","लेट"},
            {"ready","रेडी"},{"tayyar","तैयार"},{"taiyar","तैयार"},
            {"shuru","शुरू"},{"khatam","ख़त्म"},{"poora","पूरा"},
            {"pura","पूरा"},{"aadha","आधा"},{"khali","ख़ाली"},
            {"bhara","भरा"},{"garam","गरम"},{"thanda","ठंडा"},
            {"khush","ख़ुश"},{"pareshan","परेशान"},{"thaka","थका"},
            {"thaki","थकी"},{"bimar","बीमार"},{"beemar","बीमार"},
            {"sach","सच"},{"jhooth","झूठ"},{"pakka","पक्का"},
            {"zaroor","ज़रूर"},{"zarur","ज़रूर"},{"shayad","शायद"},
            {"matlab","मतलब"},{"wajah","वजह"},{"tarika","तरीक़ा"},
            {"tareeka","तरीक़ा"},{"haal","हाल"},{"khabar","ख़बर"},
            {"shukriya","शुक्रिया"},{"meherbani","मेहरबानी"},
            {"babe","बेब"},{"marc","मार्क"},{"shoaib","शोएब"},
            {"catherine","कैथरीन"},{"kat","कैट"},{"bhaiya","भैया"},
            {"arre","अरे"},{"are","अरे"},{"haan","हाँ"},{"han","हाँ"},
            {"ha","हाँ"},{"naa","ना"},{"oh","ओह"},{"wah","वाह"},
            {"allah","अल्लाह"},{"inshallah","इंशाअल्लाह"},
            {"mashallah","माशाअल्लाह"},{"namaz","नमाज़"},
            {"salah","सलाह"},{"maghrib","मग़रिब"},{"fajr","फ़ज्र"},
            {"isha","इशा"},{"asr","अस्र"},{"zuhr","ज़ुहर"},
            {"biryani","बिरयानी"},{"khichdi","खिचड़ी"},
            // english loanwords often inside Hinglish
            {"read","रीड"},{"aloud","अलाउड"},{"instant","इंस्टेंट"},
            {"offline","ऑफ़लाइन"},{"online","ऑनलाइन"},
            {"natural","नैचुरल"},{"hindi","हिंदी"},{"hinglish","हिंग्लिश"},
            {"english","इंग्लिश"},{"british","ब्रिटिश"},
            {"female","फ़ीमेल"},{"engine","इंजन"},{"model","मॉडल"},
            {"system","सिस्टम"},{"default","डिफ़ॉल्ट"},
            {"select","सेलेक्ट"},{"selected","सेलेक्टेड"},
            {"version","वर्ज़न"},{"latest","लेटेस्ट"},
            {"please","प्लीज़"},{"sorry","सॉरी"},{"thanks","थैंक्स"},
            {"thank","थैंक"},{"you","यू"},{"welcome","वेलकम"},
            {"good","गुड"},{"morning","मॉर्निंग"},{"night","नाइट"},
            {"love","लव"},{"happy","हैप्पी"},{"birthday","बर्थडे"},
            {"ok","ओके"},{"okay","ओके"},{"done","डन"},{"wait","वेट"},
            {"stop","स्टॉप"},{"start","स्टार्ट"},{"open","ओपन"},
            {"close","क्लोज़"},{"back","बैक"},{"next","नेक्स्ट"},
            {"first","फ़र्स्ट"},{"last","लास्ट"},{"new","न्यू"},
            {"old","ओल्ड"},{"big","बिग"},{"small","स्मॉल"},
            {"fast","फ़ास्ट"},{"slow","स्लो"},{"free","फ़्री"},
            {"paid","पेड"},{"price","प्राइस"},{"offer","ऑफ़र"},
            {"link","लिंक"},{"website","वेबसाइट"},{"account","अकाउंट"},
            {"login","लॉगिन"},{"password","पासवर्ड"},{"code","कोड"},
            {"data","डेटा"},{"internet","इंटरनेट"},{"wifi","वाईफ़ाई"},
            {"battery","बैटरी"},{"charge","चार्ज"},{"charger","चार्जर"},
            {"camera","कैमरा"},{"gallery","गैलरी"},{"music","म्यूज़िक"},
            {"song","सॉन्ग"},{"game","गेम"},{"movie","मूवी"},
            {"book","बुक"},{"page","पेज"},{"word","वर्ड"},
            {"line","लाइन"},{"text","टेक्स्ट"},{"note","नोट"},
            {"plan","प्लान"},{"idea","आइडिया"},{"problem","प्रॉब्लम"},
            {"issue","इश्यू"},{"solution","सॉल्यूशन"},
            {"answer","आंसर"},{"question","क्वेश्चन"},
            {"reply","रिप्लाई"},{"send","सेंड"},{"sent","सेंट"},
            {"receive","रिसीव"},{"share","शेयर"},{"save","सेव"},
            {"delete","डिलीट"},{"remove","रिमूव"},{"add","ऐड"},
            {"edit","एडिट"},{"change","चेंज"},{"changed","चेंज्ड"},{"wala","वाला"},{"wali","वाली"},
            {"wale","वाले"},{"cori","कोरी"},{"queue","क्यू"},
            {"deadline","डेडलाइन"},{"coach","कोच"},{"mode","मोड"},
            {"build","बिल्ड"},{"guide","गाइड"},{"hoon","हूँ"},
            {"support","सपोर्ट"},{"lagani","लगानी"},{"but","बट"},
            {"speed","स्पीड"},{"turant","तुरंत"},{"bolega","बोलेगा"},
            {"lagega","लगेगा"},{"padegi","पड़ेगी"},{"padega","पड़ेगा"},
            {"karega","करेगा"},{"jayega","जाएगा"},{"aayegi","आएगी"},
            {"hogi","होगी"},{"rahega","रहेगा"},{"milegi","मिलेगी"},
            {"chahiye","चाहिए"},{"samajh","समझ"},{"dekhna","देखना"},
            {"sunna","सुनना"},{"bolna","बोलना"},{"karne","करने"},
            {"hone","होने"},{"jaane","जाने"},{"aane","आने"},
        };
        for (String[] e : d) DICT.put(e[0], e[1]);
    }

    private static final Pattern WORD =
        Pattern.compile("[A-Za-z]+(?:'[A-Za-z]+)?");

    public static boolean hasDevanagari(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '\u0900' && ch <= '\u097F') return true;
        }
        return false;
    }

    // Transliterate every roman word; punctuation, digits and any
    // existing Devanagari are preserved.
    public static String toDevanagari(String text) {
        if (text == null || text.isEmpty()) return text;
        Matcher m = WORD.matcher(text);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String w = m.group();
            String rep = DICT.get(w.toLowerCase(java.util.Locale.ROOT));
            if (rep == null) rep = phonetic(w.toLowerCase(java.util.Locale.ROOT));
            m.appendReplacement(out, Matcher.quoteReplacement(rep));
        }
        m.appendTail(out);
        return out.toString();
    }

    // ---- phonetic fallback ----
    private static final String[][] CONS = {
        {"ksh","क्ष"},{"chh","छ"},{"kh","ख"},{"gh","घ"},{"ch","च"},
        {"jh","झ"},{"th","थ"},{"dh","ध"},{"ph","फ"},{"bh","भ"},
        {"sh","श"},{"zh","झ़"},{"tr","त्र"},{"gy","ज्ञ"},
        {"k","क"},{"g","ग"},{"c","क"},{"j","ज"},{"z","ज़"},
        {"t","त"},{"d","द"},{"n","न"},{"p","प"},{"b","ब"},
        {"f","फ़"},{"m","म"},{"y","य"},{"r","र"},{"l","ल"},
        {"v","व"},{"w","व"},{"s","स"},{"h","ह"},{"q","क़"},
        {"x","क्स"},
    };
    // vowel: {roman, independent, matra}  ("a" = inherent schwa)
    private static final String[][] VOW = {
        {"aa","आ","ा"},{"ee","ई","ी"},{"ii","ई","ी"},
        {"oo","ऊ","ू"},{"uu","ऊ","ू"},{"ai","ऐ","ै"},
        {"au","औ","ौ"},{"ei","ए","े"},{"ou","ओ","ो"},
        {"a","अ",""},{"e","ए","े"},{"i","इ","ि"},
        {"o","ओ","ो"},{"u","उ","ु"},
    };

    private static String[] match(String[][] table, String w, int i) {
        for (String[] e : table)
            if (w.startsWith(e[0], i)) return e;
        return null;
    }

    static String phonetic(String w) {
        if (w.endsWith("'s")) w = w.substring(0, w.length() - 2);
        w = w.replace("'", "");
        StringBuilder out = new StringBuilder();
        int i = 0, n = w.length();
        boolean prevCons = false;
        while (i < n) {
            // nasal before a consonant -> anusvara (hindi, band...)
            if ((w.charAt(i) == 'n' || w.charAt(i) == 'm')
                    && prevCons && i + 1 < n
                    && match(CONS, w, i + 1) != null
                    && match(VOW, w, i + 1) == null) {
                out.append('ं');
                i++;
                prevCons = false;
                continue;
            }
            String[] v = match(VOW, w, i);
            if (v != null) {
                // vowel with no preceding consonant (word start or
                // after another vowel): independent form. After a
                // consonant the matra was already attached below, so
                // reaching here means independent.
                out.append(v[1]);
                i += v[0].length();
                prevCons = false;
                continue;
            }
            String[] c = match(CONS, w, i);
            if (c == null) { i++; continue; }
            i += c[0].length();
            // geminate: same consonant again -> halant + consonant
            String[] v2 = i < n ? match(VOW, w, i) : null;
            if (v2 != null) {
                // word-final single "a" is usually long aa in
                // Hinglish spelling (bolega, wala, hona)
                String matra = v2[2];
                if (v2[0].equals("a") && i + 1 == n && n >= 4)
                    matra = "ा";
                out.append(c[1]).append(matra);
                i += v2[0].length();
                prevCons = false;
            } else if (i < n && match(CONS, w, i) != null) {
                // consonant cluster: halant, next consonant follows
                out.append(c[1]).append('्');
                prevCons = true;
            } else {
                // word-final consonant: inherent schwa is dropped
                // in Hindi reading, no halant needed (kar -> कर)
                out.append(c[1]);
                prevCons = true;
            }
        }
        return out.toString();
    }
}
