package main

/**
 * Name matching for the sector search, with pinyin support.
 *
 * A sector can be found by its displayed name, by the full pinyin of that name, or by the
 * initials of each syllable: `沙丘`, `shaqiu` and `sq` all match "沙丘". Latin text is matched
 * case-insensitively, so English sector names work the same way.
 *
 * The pinyin comes from [SectorPinyinTable], which covers GB2312; characters outside it fall back
 * to their own literal value, so they can still be found by typing the character itself.
 */
object SectorSearch{

    /** Cached per-name search data; sector names rarely change while the game runs. */
    private val cache = HashMap<String, Candidate>()

    /** A name prepared for matching: plain text, full pinyin and pinyin initials. */
    private class Candidate(val plain: String, val full: String, val initials: String)

    /**
     * @return true if [name] matches [query]. An empty query matches everything.
     */
    fun matches(name: String, query: String): Boolean{
        val q = normalize(query)
        if(q.isEmpty()) return true

        val candidate = cache.getOrPut(name) { build(name) }

        //digits can also match the sector's own name, which is used when no name is set
        return candidate.plain.contains(q) ||
            candidate.full.contains(q) ||
            candidate.initials.contains(q)
    }

    /** @return the query with case and separators removed, so "Sha Qiu" and "shaqiu" behave alike. */
    private fun normalize(text: String): String{
        val out = StringBuilder(text.length)
        for(c in text){
            val lower = c.lowercaseChar()
            if(lower.isLetterOrDigit()) out.append(lower)
        }
        return out.toString()
    }

    private fun build(name: String): Candidate{
        val plain = StringBuilder(name.length)
        val full = StringBuilder(name.length * 3)
        val initials = StringBuilder(name.length)

        //true at the start of a word, so latin initials become "ff" for "Frozen Forest"
        var wordStart = true

        for(c in name){
            if(isHan(c)){
                val syllable = pinyinOf(c)
                plain.append(c)
                //unknown characters keep their literal value so they can still be typed directly
                full.append(if(syllable.isEmpty()) c else syllable)
                initials.append(if(syllable.isEmpty()) c else syllable[0])
                wordStart = true
            }else if(c.isLetterOrDigit()){
                val lower = c.lowercaseChar()
                plain.append(lower)
                full.append(lower)
                if(wordStart) initials.append(lower)
                wordStart = false
            }else{
                //separators (space, dash, punctuation) start a new word
                wordStart = true
            }
        }

        return Candidate(plain.toString(), full.toString(), initials.toString())
    }

    private fun isHan(c: Char): Boolean = c in '\u3400'..'\u9FFF'

    /** @return the toneless pinyin of [c], or an empty string when the character is not covered. */
    fun pinyinOf(c: Char): String{
        val chars = SectorPinyinTable.chars
        val indices = SectorPinyinTable.indices

        var low = 0
        var high = chars.length - 1

        while(low <= high){
            val mid = (low + high) ushr 1
            val value = chars[mid]

            when{
                value == c -> {
                    val index = indices[mid].code - 0x100
                    return if(index in SectorPinyinTable.syllables.indices) SectorPinyinTable.syllables[index] else ""
                }
                value < c -> low = mid + 1
                else -> high = mid - 1
            }
        }

        return ""
    }
}
