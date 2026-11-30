package com.dopdop.bopdop.data.lyrics

/**
 * Urdu → Roman Urdu, the way song lyrics are usually typed ("دل" → "dil", "محبت" → "mohabbat").
 *
 * Written Urdu mostly leaves short vowels out, so letter rules alone can't know "dil" from "dal".
 * The words songs use most come from a list, spelled the common way; anything else goes through
 * rules: long vowels from their letters (ا آ و ی ے), aspiration (بھ → bh), the nasal ں, a final ہ
 * as "a", vowel marks when the text has them, and an "a" between two bare consonants as the best
 * guess. Arabic-language lyrics don't come here (see [isUrdu]).
 */
object UrduRoman {
    /** Letters only Urdu uses (ٹ ڈ ڑ ں ھ ہ ے ۓ): Arabic and Persian lyrics keep their own reading. */
    fun isUrdu(text: String) = text.any { it in "ٹڈڑںھہےۓ" }

    // Punctuation first, so "دل؟" is the word "دل" and a question mark.
    fun line(text: String): String = Regex("[\\u0600-\\u06FF\\u0750-\\u077F\\uFB50-\\uFDFF\\uFE70-\\uFEFF]+")
        .replace(text.replace('،', ',').replace('؟', '?').replace('۔', '.')) { word(it.value) }

    private val WORDS = mapOf(
        "دل" to "dil", "میں" to "mein", "ہے" to "hai", "ہیں" to "hain", "تم" to "tum", "تو" to "tu", "کیا" to "kya",
        "کو" to "ko", "سے" to "se", "کی" to "ki", "کا" to "ka", "کے" to "ke", "نہ" to "na", "نہیں" to "nahin",
        "پیار" to "pyaar", "عشق" to "ishq", "محبت" to "mohabbat", "یار" to "yaar", "جان" to "jaan", "آنکھیں" to "aankhein",
        "آنکھوں" to "aankhon", "خدا" to "khuda", "رات" to "raat", "دن" to "din", "زندگی" to "zindagi", "تیرے" to "tere",
        "میرے" to "mere", "تیری" to "teri", "میری" to "meri", "تیرا" to "tera", "میرا" to "mera", "ہم" to "hum", "اب" to "ab",
        "کبھی" to "kabhi", "آج" to "aaj", "کل" to "kal", "ساتھ" to "saath", "بات" to "baat", "درد" to "dard", "صنم" to "sanam",
        "دعا" to "dua", "رب" to "rab", "جو" to "jo", "وہ" to "woh", "یہ" to "yeh", "بھی" to "bhi", "اور" to "aur", "پر" to "par",
        "پھر" to "phir", "کیسے" to "kaise", "کیوں" to "kyun", "تجھے" to "tujhe", "مجھے" to "mujhe", "تجھ" to "tujh",
        "مجھ" to "mujh", "ہو" to "ho", "تھا" to "tha", "تھی" to "thi", "تھے" to "the", "گیا" to "gaya", "گئی" to "gayi",
        "دیا" to "diya", "لیا" to "liya", "کر" to "kar", "مولا" to "maula", "اللہ" to "Allah", "نظر" to "nazar",
        "چاند" to "chaand", "سجدہ" to "sajda", "محبوب" to "mehboob", "یاد" to "yaad", "دیوانہ" to "deewana", "پیا" to "piya",
        "سانس" to "saans", "خواب" to "khwaab", "آسمان" to "aasmaan", "زمین" to "zameen", "روح" to "rooh", "نور" to "noor",
        "پل" to "pal", "سفر" to "safar", "منزل" to "manzil", "راہ" to "raah", "دھڑکن" to "dhadkan", "جانا" to "jaana",
        "آنا" to "aana", "کچھ" to "kuch", "سب" to "sab", "کوئی" to "koi", "کہاں" to "kahan", "یہاں" to "yahan",
        "وہاں" to "wahan", "ایک" to "ek", "اپنا" to "apna", "اپنی" to "apni", "اپنے" to "apne", "ہوا" to "hua",
        "ہوں" to "hoon", "رہا" to "raha", "رہی" to "rahi", "رہے" to "rahe", "سکتا" to "sakta", "چاہیے" to "chahiye",
        "جب" to "jab", "تک" to "tak", "لیے" to "liye", "دنیا" to "duniya", "عاشق" to "aashiq", "قسم" to "qasam",
        "وفا" to "wafa", "جفا" to "jafa", "غم" to "gham", "خوشی" to "khushi", "آنسو" to "aansu", "ملنا" to "milna",
        "دیکھا" to "dekha", "دیکھو" to "dekho", "سنو" to "suno", "کہو" to "kaho", "چلو" to "chalo", "آؤ" to "aao",
    )

    private val CONS = mapOf(
        'ب' to "b", 'پ' to "p", 'ت' to "t", 'ٹ' to "t", 'ث' to "s", 'ج' to "j", 'چ' to "ch", 'ح' to "h", 'خ' to "kh",
        'د' to "d", 'ڈ' to "d", 'ذ' to "z", 'ر' to "r", 'ڑ' to "r", 'ز' to "z", 'ژ' to "zh", 'س' to "s", 'ش' to "sh",
        'ص' to "s", 'ض' to "z", 'ط' to "t", 'ظ' to "z", 'غ' to "gh", 'ف' to "f", 'ق' to "q", 'ک' to "k", 'ك' to "k",
        'گ' to "g", 'ل' to "l", 'م' to "m", 'ن' to "n", 'ہ' to "h", 'ه' to "h",
    )

    private fun word(w: String): String {
        val bare = w.filterNot { it in "ًٌٍَُِّْٰ" }
        WORDS[bare]?.let { return it }
        val out = StringBuilder()
        // True when the last thing written was a consonant still waiting for a vowel.
        var bareCons = false
        var i = 0
        while (i < w.length) {
            val c = w[i]
            val next = w.getOrNull(i + 1)
            val last = i == w.lastIndex
            when {
                c == 'ھ' -> { out.append('h') }                                   // aspiration: bh, ph, kh…
                c == 'َ' -> { out.append('a'); bareCons = false }             // zabar
                c == 'ِ' -> { out.append('i'); bareCons = false }             // zer
                c == 'ُ' -> { out.append('u'); bareCons = false }             // pesh
                c == 'ً' -> { out.append("an"); bareCons = false }            // tanween
                c == 'ّ' -> { out.lastOrNull()?.let { out.append(it) } }      // shadda: double it
                c in "ٌٍْٰ" -> {}
                c == 'آ' -> { out.append("aa"); bareCons = false }
                c == 'ا' -> { out.append(if (i == 0) "a" else if (last) "a" else "aa"); bareCons = false }
                c == 'ع' -> { if (i == 0 && next != null && next !in "اوی") out.append('a'); bareCons = false }
                c == 'ء' || c == 'ئ' -> { if (bareCons) out.append('i'); bareCons = false }
                c == 'و' -> {
                    if (i == 0) { out.append('w'); bareCons = true }
                    else { out.append(if (last) "o" else "o"); bareCons = false }
                }
                c == 'ی' || c == 'ي' || c == 'ى' -> {
                    if (i == 0) { out.append('y'); bareCons = true }
                    else { out.append(if (last) "i" else "i"); bareCons = false }
                }
                c == 'ے' || c == 'ۓ' -> { out.append('e'); bareCons = false }
                c == 'ں' -> { out.append('n'); bareCons = false }
                c == 'ۂ' || c == 'ة' -> { out.append('a'); bareCons = false }
                (c == 'ہ' || c == 'ه') && last && i > 0 -> { out.append('a'); bareCons = false }   // final ہ: سجدہ → sajda
                c in CONS -> {
                    // Two bare consonants in a row: guess an "a", except right before a word-final vowel, where
                    // spoken Urdu drops it, as Hindi does (نغمہ → naghma, not naghama).
                    val finalVowel = i + 1 == w.lastIndex && next != null && next in "اہہےیو"
                    if (bareCons && next != 'ھ' && !finalVowel) out.append('a')
                    out.append(CONS.getValue(c)); bareCons = true
                }
                else -> { out.append(c); bareCons = false }
            }
            i++
        }
        return out.toString()
    }
}
