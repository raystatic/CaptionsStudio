package com.raystatic.captionsstudio.media

/**
 * Lightweight 100% offline Devanagari → conversational Roman Hinglish transliterator.
 * Used as an automatic fallback when on-device Speech Recognition outputs Devanagari Hindi
 * (e.g. `Basic/hi-IN`) and on-device Gemini Nano Prompt API is unavailable on the device.
 */
object DevanagariToHinglish {

    private val independentVowels = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee",
        'उ' to "u", 'ऊ' to "oo", 'ऋ' to "ri",
        'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au",
        'ऑ' to "o", 'ऍ' to "e",
    )

    private val matras = mapOf(
        'ा' to "a", 'ि' to "i", 'ी' to "ee",
        'ु' to "u", 'ू' to "oo", 'ृ' to "ri",
        'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au",
        'ॉ' to "o", 'ॅ' to "e",
    )

    private val consonants = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "ng",
        'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "ny",
        'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
        'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
        'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
        'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v",
        'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
        'ळ' to "l",
    )

    private val nuktaOverrides = mapOf(
        'क' to "q", 'ख' to "kh", 'ग' to "gh",
        'ज' to "z", 'ड' to "r", 'ढ' to "rh", 'फ' to "f",
    )

    private val commonWordMap = mapOf(
        "तो" to "toh",
        "कैसे" to "kaise",
        "हैं" to "hain",
        "है" to "hai",
        "हूं" to "hoon",
        "हूँ" to "hoon",
        "सब" to "sab",
        "आज" to "aaj",
        "था" to "tha",
        "थी" to "thi",
        "थे" to "the",
        "मतलब" to "matlab",
        "जिसका" to "jiska",
        "जिसके" to "jiske",
        "मैंने" to "maine",
        "मैं" to "main",
        "मेरी" to "meri",
        "मेरा" to "mera",
        "अपने" to "apne",
        "नए" to "naye",
        "नये" to "naye",
        "पहली" to "pehli",
        "पहला" to "pehla",
        "पहले" to "pehle",
        "बार" to "baar",
        "बहुत" to "bohot",
        "बहोत" to "bohot",
        "फिर" to "phir",
        "और" to "aur",
        "के" to "ke",
        "की" to "ki",
        "का" to "ka",
        "को" to "ko",
        "से" to "se",
        "में" to "mein",
        "पे" to "pe",
        "पर" to "par",
        "साथ" to "saath",
        "बाद" to "baad",
        "तक" to "tak",
        "जब" to "jab",
        "अब" to "ab",
        "नहीं" to "nahi",
        "नही" to "nahi",
        "कोई" to "koi",
        "बात" to "baat",
        "बिना" to "bina",
        "भी" to "bhi",
        "दिया" to "diya",
        "लिया" to "liya",
        "गए" to "gaye",
        "गई" to "gayi",
        "आया" to "aaya",
        "कर" to "kar",
        "मंडे" to "Monday",
        "लेग" to "leg",
        "डे" to "day",
        "स्क्वाट" to "squat",
        "स्क्वॉट" to "squat",
        "सेट" to "set",
        "रेप" to "rep",
        "रेप्स" to "reps",
        "क्लीन" to "clean",
        "स्पॉट" to "spot",
        "लिफ्ट" to "lift",
        "नेक्स्ट" to "next",
        "टाइम" to "time",
        "वर्किंग" to "working",
        "सेकंड" to "second",
        "मैंडेटरी" to "mandatory",
        "इजीली" to "easily",
        "ईजीली" to "easily",
        "ट्राई" to "try",
        "नी" to "knee",
        "स्लीव्स" to "sleeves",
        "गिव" to "give",
        "अप" to "up",
        "रॉ" to "raw",
        "केजी" to "kg",
        "बट" to "but",
        "एंड" to "and",
    )

    fun containsDevanagari(text: String): Boolean =
        text.any { it in '\u0900'..'\u097F' }

    fun transliterate(input: String): String {
        if (!containsDevanagari(input)) return input
        return input.split(Regex("\\s+")).joinToString(" ") { rawToken ->
            transliterateWord(rawToken)
        }.replace("।", ".").trim()
    }

    private fun transliterateWord(rawToken: String): String {
        if (!containsDevanagari(rawToken)) return rawToken
        val leading = rawToken.takeWhile { it !in '\u0900'..'\u097F' }
        val trailing = rawToken.takeLastWhile { it !in '\u0900'..'\u097F' }
        val core = rawToken.substring(leading.length, (rawToken.length - trailing.length).coerceAtLeast(leading.length))
        if (core.isEmpty()) return rawToken

        commonWordMap[core]?.let { mapped ->
            return leading + mapped + trailing
        }

        val sb = StringBuilder()
        var i = 0
        while (i < core.length) {
            val ch = core[i]
            when {
                ch in independentVowels -> {
                    sb.append(independentVowels[ch])
                    i++
                }
                ch in consonants -> {
                    val hasNukta = i + 1 < core.length && core[i + 1] == '़'
                    val base = if (hasNukta) nuktaOverrides[ch] ?: consonants[ch]!! else consonants[ch]!!
                    sb.append(base)
                    i += if (hasNukta) 2 else 1

                    if (i < core.length && core[i] == '्') {
                        // Halant suppresses inherent vowel 'a'
                        i++
                    } else if (i < core.length && core[i] in matras) {
                        sb.append(matras[core[i]])
                        i++
                    } else if (i < core.length && core[i] !in setOf('ं', 'ँ', 'ः')) {
                        // Inherent schwa inside word (dropped at final consonant in Hindi)
                        sb.append('a')
                    } else if (i < core.length && core[i] in setOf('ं', 'ँ')) {
                        sb.append('a')
                    }
                }
                ch == 'ं' || ch == 'ँ' -> {
                    val next = core.getOrNull(i + 1)
                    val nasal = if (next in setOf('प', 'फ', 'ब', 'भ', 'म')) "m" else "n"
                    sb.append(nasal)
                    i++
                }
                ch == 'ः' -> {
                    sb.append('h')
                    i++
                }
                ch in '०'..'९' -> {
                    sb.append(('0'.code + (ch.code - '०'.code)).toChar())
                    i++
                }
                else -> {
                    sb.append(ch)
                    i++
                }
            }
        }
        return leading + sb.toString() + trailing
    }
}
