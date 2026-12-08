package com.often.zhuyin

import android.content.Context
import java.util.TreeMap

class Cand(val text: String, val freq: Int, val syllables: Int, val tones: String)

object Dict {
    private val TONES = "ˊˇˋ˙"
    private val map = TreeMap<String, ArrayList<Cand>>()
    private val t2s = HashMap<String, String>()
    private val learn = HashMap<String, Int>()
    private var maxT2s = 1
    @Volatile var loaded = false
        private set

    fun stripTones(s: String): String {
        val sb = StringBuilder()
        for (c in s) if (TONES.indexOf(c) < 0) sb.append(c)
        return sb.toString()
    }

    fun load(ctx: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            ctx.assets.open("dict.tsv").bufferedReader().useLines { lines ->
                for (line in lines) {
                    val p = line.split('\t')
                    if (p.size < 3) continue
                    val freq = p[1].toIntOrNull() ?: continue
                    val sylls = p[2].trim().split(' ').filter { it.isNotEmpty() }
                    if (sylls.isEmpty()) continue
                    val tones = StringBuilder()
                    val key = StringBuilder()
                    for ((i, s) in sylls.withIndex()) {
                        if (i > 0) key.append(' ')
                        key.append(stripTones(s))
                        val last = s[s.length - 1]
                        tones.append(if (TONES.indexOf(last) >= 0) last else ' ')
                    }
                    val k = key.toString()
                    var list = map[k]
                    if (list == null) {
                        list = ArrayList()
                        map[k] = list
                    }
                    list.add(Cand(p[0], freq, sylls.size, tones.toString()))
                }
            }
            ctx.assets.open("t2s.tsv").bufferedReader().useLines { lines ->
                for (line in lines) {
                    val p = line.split('\t')
                    if (p.size < 2) continue
                    t2s[p[0]] = p[1]
                    if (p[0].length > maxT2s) maxT2s = p[0].length
                }
            }
            val lp = ctx.getSharedPreferences("ime_learn", Context.MODE_PRIVATE)
            for ((k, v) in lp.all) {
                if (v is Int) learn[k] = v
            }
            loaded = true
        }
    }

    private fun score(c: Cand): Int = c.freq + minOf(learn[c.text] ?: 0, 50) * 3000

    fun recordPick(ctx: Context, text: String) {
        val n = (learn[text] ?: 0) + 1
        learn[text] = n
        ctx.getSharedPreferences("ime_learn", Context.MODE_PRIVATE).edit().putInt(text, n).apply()
    }

    fun clearLearn(ctx: Context) {
        learn.clear()
        ctx.getSharedPreferences("ime_learn", Context.MODE_PRIVATE).edit().clear().apply()
    }

    /** syllables: typed zhuyin without tones; tones: tone char per syllable or ' ' when unspecified. */
    fun lookup(syllables: List<String>, tones: List<Char>, limit: Int): List<Cand> {
        if (!loaded || syllables.isEmpty()) return emptyList()
        val q = syllables.joinToString(" ")
        val n = syllables.size
        val sub = map.subMap(q, q + "￿")
        val out = ArrayList<Cand>()
        for ((_, list) in sub) {
            for (c in list) {
                var good = true
                for (i in 0 until n) {
                    val want = tones[i]
                    if (want == ' ') continue
                    val have = c.tones[i]
                    if (want == '1') {
                        if (have != ' ') { good = false; break }
                    } else if (have != want) { good = false; break }
                }
                if (good) out.add(c)
            }
        }
        out.sortWith(Comparator { a, b ->
            val ea = if (a.syllables == n) 0 else 1
            val eb = if (b.syllables == n) 0 else 1
            if (ea != eb) ea - eb
            else if (ea == 1 && a.syllables != b.syllables) a.syllables - b.syllables
            else score(b) - score(a)
        })
        val res = ArrayList<Cand>()
        val seen = HashSet<String>()
        for (c in out) {
            if (seen.add(c.text)) {
                res.add(c)
                if (res.size >= limit) break
            }
        }
        return res
    }


    private fun bestSpan(syl: List<String>, tones: List<Char>, from: Int, to: Int): Cand? {
        val sb = StringBuilder()
        for (k in from until to) {
            if (k > from) sb.append(' ')
            sb.append(syl[k])
        }
        val list = map[sb.toString()] ?: return null
        var best: Cand? = null
        for (c in list) {
            var ok = true
            for (k in from until to) {
                val want = tones[k]
                if (want == ' ') continue
                val have = c.tones[k - from]
                if (want == '1') {
                    if (have != ' ') { ok = false; break }
                } else if (have != want) { ok = false; break }
            }
            if (ok && (best == null || score(c) > score(best))) best = c
        }
        return best
    }

    /** Whole-sentence conversion (dynamic programming over phrase scores). Returns null if not all syllables are complete. */
    fun compose(syl: List<String>, tones: List<Char>): String? {
        val n = syl.size
        if (!loaded || n < 2) return null
        val best = DoubleArray(n + 1) { -1e18 }
        val backJ = IntArray(n + 1) { -1 }
        val backS = arrayOfNulls<String>(n + 1)
        best[0] = 0.0
        for (i in 1..n) {
            for (j in maxOf(0, i - 8) until i) {
                if (best[j] < -1e17) continue
                val c = bestSpan(syl, tones, j, i) ?: continue
                val sc = best[j] + Math.log(maxOf(score(c), 1).toDouble() / 5.0e6)
                if (sc > best[i]) {
                    best[i] = sc
                    backJ[i] = j
                    backS[i] = c.text
                }
            }
        }
        if (best[n] < -1e17) return null
        val parts = ArrayList<String>()
        var i = n
        while (i > 0) {
            parts.add(backS[i] ?: return null)
            i = backJ[i]
        }
        parts.reverse()
        return parts.joinToString("")
    }

    fun toSimplified(s: String): String {
        if (t2s.isEmpty()) return s
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            var matched = false
            var len = minOf(maxT2s, s.length - i)
            while (len >= 1) {
                val r = t2s[s.substring(i, i + len)]
                if (r != null) {
                    sb.append(r)
                    i += len
                    matched = true
                    break
                }
                len--
            }
            if (!matched) {
                sb.append(s[i])
                i++
            }
        }
        return sb.toString()
    }
}
