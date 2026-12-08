package com.often.zhuyin

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class ImeService : InputMethodService() {

    enum class Mode { ZHUYIN, ENGLISH, SYMBOL, EMOJI, HAND, TOOLS, CLIP, EDIT, TBSET }

    private class Parsed(val syl: List<String>, val tones: List<Char>, val raw: List<String>)

    private lateinit var theme: Theme
    private lateinit var rootView: LinearLayout
    private lateinit var previewView: TextView
    private lateinit var candBar: LinearLayout
    private lateinit var candScroll: HorizontalScrollView
    private lateinit var toolbar: LinearLayout
    private lateinit var expandBtn: TextView
    private var candExpanded = false
    private var curCands: List<Cand> = emptyList()
    private lateinit var body: FrameLayout

    private var mode = Mode.ZHUYIN
    private var simplified = false
    private var shift = false
    private val comp = StringBuilder()
    private var emojiCat = 0
    private var hwView: HandwriteView? = null
    private var recognizer: SpeechRecognizer? = null
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        Thread { Dict.load(applicationContext) }.start()
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.addPrimaryClipChangedListener { addClip(cm) }
        } catch (e: Throwable) {
        }
    }

    override fun onCreateInputView(): View {
        loadSettings()
        theme = curTheme()
        return buildRoot()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        comp.setLength(0)
        if (info != null) {
            val cls = info.inputType and InputType.TYPE_MASK_CLASS
            val variation = info.inputType and InputType.TYPE_MASK_VARIATION
            mode = when {
                cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE -> {
                    symPage = 1
                    Mode.SYMBOL
                }
                cls == InputType.TYPE_CLASS_TEXT && (
                        variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                                variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                                variation == InputType.TYPE_TEXT_VARIATION_URI) -> Mode.ENGLISH
                else -> Mode.ZHUYIN
            }
        }
        if (this::body.isInitialized) {
            refreshAll()
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        hidePreview()
        comp.setLength(0)
        stopVoice()
    }

    override fun onDestroy() {
        stopVoice()
        super.onDestroy()
    }

    // ---------- helpers ----------
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun bg(color: Int): Drawable {
        val n = GradientDrawable()
        n.setColor(color)
        n.cornerRadius = dp(6).toFloat()
        val p = GradientDrawable()
        p.setColor(theme.accent)
        p.cornerRadius = dp(6).toFloat()
        p.alpha = 140
        val sl = StateListDrawable()
        sl.addState(intArrayOf(android.R.attr.state_pressed), p)
        sl.addState(intArrayOf(), n)
        return sl
    }

    private fun keyBg(color: Int): Drawable {
        val shadow = GradientDrawable()
        shadow.setColor(Color.argb(70, 0, 0, 0))
        shadow.cornerRadius = dp(7).toFloat()
        val top = GradientDrawable()
        top.setColor(color)
        top.cornerRadius = dp(7).toFloat()
        val ld = LayerDrawable(arrayOf<Drawable>(shadow, top))
        ld.setLayerInset(1, 0, 0, 0, dp(2))
        val p = GradientDrawable()
        p.setColor(theme.accent)
        p.cornerRadius = dp(7).toFloat()
        p.alpha = 150
        val sl = StateListDrawable()
        sl.addState(intArrayOf(android.R.attr.state_pressed), p)
        sl.addState(intArrayOf(), ld)
        return sl
    }

    private var previewPopup: PopupWindow? = null

    private fun showPreview(v: View, text: String) {
        hidePreview()
        try {
            val t = label(text, 28f, theme.text)
            t.background = bg(theme.key)
            val w = dp(56)
            val h = dp(66)
            val pw = PopupWindow(t, w, h)
            pw.isTouchable = false
            pw.isFocusable = false
            pw.isClippingEnabled = false
            val loc = IntArray(2)
            v.getLocationInWindow(loc)
            pw.showAtLocation(v, Gravity.NO_GRAVITY, loc[0] + v.width / 2 - w / 2, loc[1] - h - dp(2))
            previewPopup = pw
        } catch (e: Throwable) {
        }
    }

    private fun hidePreview() {
        try {
            previewPopup?.dismiss()
        } catch (e: Throwable) {
        }
        previewPopup = null
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }

    private fun label(text: String, sizeSp: Float, color: Int): TextView {
        val tv = TextView(this)
        tv.text = text
        tv.textSize = sizeSp
        tv.setTextColor(color)
        tv.gravity = Gravity.CENTER
        return tv
    }

    private fun key(text: String, weight: Float, alt: Boolean, sizeSp: Float, onTap: () -> Unit): TextView {
        val tv = label(text, sizeSp * fs(), theme.text)
        tv.background = keyBg(if (alt) theme.keyAlt else theme.key)
        if (text.length == 1 && text != "⇧" && text != "⇪" && text != "↵" && text != "⌫") {
            tv.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> showPreview(v, text)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> hidePreview()
                }
                false
            }
        }
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight)
        lp.setMargins(dp(2), dp(3), dp(2), dp(3))
        tv.layoutParams = lp
        tv.setOnClickListener {
            fx(it)
            onTap()
        }
        return tv
    }

    private fun row(vararg views: View): LinearLayout {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        r.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowH())
        for (v in views) r.addView(v)
        return r
    }

    private fun repeatable(tv: TextView, action: () -> Unit) {
        val h = Handler(Looper.getMainLooper())
        val r = object : Runnable {
            override fun run() {
                action()
                h.postDelayed(this, 55)
            }
        }
        tv.setOnClickListener(null)
        tv.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    action()
                    h.postDelayed(r, 400)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    h.removeCallbacks(r)
                }
            }
            true
        }
    }

    // ---------- root layout ----------
    private fun buildRoot(): View {
        theme = curTheme()
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(theme.bg)
        rootView = root

        // candidate row
        val candRow = LinearLayout(this)
        candRow.orientation = LinearLayout.HORIZONTAL
        candRow.gravity = Gravity.CENTER_VERTICAL
        candRow.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44))
        previewView = label("", 16f, theme.accent)
        previewView.setPadding(dp(10), 0, dp(6), 0)
        candRow.addView(previewView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        candScroll = HorizontalScrollView(this)
        candScroll.isHorizontalScrollBarEnabled = false
        candBar = LinearLayout(this)
        candBar.orientation = LinearLayout.HORIZONTAL
        candBar.gravity = Gravity.CENTER_VERTICAL
        candScroll.addView(candBar, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        candRow.addView(candScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        expandBtn = label("▾", 20f, theme.text)
        expandBtn.visibility = View.GONE
        expandBtn.setOnClickListener {
            candExpanded = !candExpanded
            expandBtn.text = if (candExpanded) "▴" else "▾"
            buildBody()
        }
        candRow.addView(expandBtn, LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(candRow)

        // toolbar
        toolbar = LinearLayout(this)
        toolbar.orientation = LinearLayout.HORIZONTAL
        toolbar.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38))
        root.addView(toolbar)

        body = FrameLayout(this)
        root.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        refreshAll()
        return root
    }

    private fun refreshAll() {
        buildToolbar()
        buildBody()
        updateComposing()
    }

    private fun toolBtn(text: String, active: Boolean, onTap: () -> Unit): TextView {
        val tv = label(text, 15f, if (active) theme.accent else theme.text)
        tv.background = bg(if (active) theme.keyAlt else theme.bg)
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        lp.setMargins(dp(1), dp(2), dp(1), dp(2))
        tv.layoutParams = lp
        tv.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onTap()
        }
        return tv
    }

    private val tbItems = listOf(
        "zy" to "注音", "en" to "英文", "sym" to "符號", "emoji" to "表情", "hand" to "手寫",
        "mic" to "語音", "fan" to "繁簡", "theme" to "主題", "ime" to "切換輸入法"
    )

    private fun buildToolbar() {
        toolbar.removeAllViews()
        for (p in tbItems) {
            if (tbHidden.contains(p.first)) continue
            when (p.first) {
                "zy" -> toolbar.addView(toolBtn("注音", mode == Mode.ZHUYIN) { switchMode(Mode.ZHUYIN) })
                "en" -> toolbar.addView(toolBtn("EN", mode == Mode.ENGLISH) { switchMode(Mode.ENGLISH) })
                "sym" -> toolbar.addView(toolBtn("符", mode == Mode.SYMBOL) { symPage = 0; switchMode(Mode.SYMBOL) })
                "emoji" -> toolbar.addView(toolBtn("😀", mode == Mode.EMOJI) { switchMode(Mode.EMOJI) })
                "hand" -> toolbar.addView(toolBtn("✍", mode == Mode.HAND) { switchMode(Mode.HAND) })
                "mic" -> toolbar.addView(toolBtn("🎤", false) { startVoice() })
                "fan" -> toolbar.addView(toolBtn(if (simplified) "简" else "繁", false) { toggleSimplified() })
                "theme" -> toolbar.addView(toolBtn("🎨", false) { cycleTheme() })
                "ime" -> toolbar.addView(toolBtn("⌨", false) { pickIme() })
            }
        }
        toolbar.addView(toolBtn("🧰", mode == Mode.TOOLS) { switchMode(Mode.TOOLS) })
    }

    private fun switchMode(m: Mode) {
        hidePreview()
        commitRawComposing()
        mode = m
        shift = false
        refreshAll()
    }

    private fun toggleSimplified() {
        simplified = !simplified
        getSharedPreferences("ime_prefs", MODE_PRIVATE).edit().putBoolean("simplified", simplified).apply()
        buildToolbar()
        toast(if (simplified) "輸出：簡體" else "輸出：繁體")
    }

    private fun cycleTheme() {
        Themes.set(this, (Themes.index(this) + 1) % Themes.all.size)
        setInputView(buildRoot())
        toast("主題：" + Themes.current(this).name)
    }

    private fun pickIme() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showInputMethodPicker()
    }

    private fun buildBody() {
        body.removeAllViews()
        hwView = null
        if (candExpanded && curCands.isNotEmpty()) {
            body.addView(candGrid())
            return
        }
        val v = when (mode) {
            Mode.ZHUYIN -> zhuyinKeyboard()
            Mode.ENGLISH -> englishKeyboard()
            Mode.SYMBOL -> symbolKeyboard()
            Mode.EMOJI -> emojiPanel()
            Mode.HAND -> handPanel()
            Mode.TOOLS -> toolsPanel()
            Mode.CLIP -> clipPanel()
            Mode.EDIT -> editPanel()
            Mode.TBSET -> tbSetPanel()
        }
        if (oneHand != 0 && (mode == Mode.ZHUYIN || mode == Mode.ENGLISH || mode == Mode.SYMBOL)) {
            val w = (resources.displayMetrics.widthPixels * 0.8f).toInt()
            val lp = FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.gravity = if (oneHand == 1) Gravity.START else Gravity.END
            body.addView(v, lp)
        } else {
            body.addView(v)
        }
    }

    // ---------- output ----------
    private fun convert(s: String): String = if (simplified) Dict.toSimplified(s) else s

    private fun commit(s: String) {
        val ic = currentInputConnection ?: return
        ic.commitText(s, 1)
    }

    private fun commitCjk(s: String) = commit(convert(s))

    private fun sendKey(code: Int) {
        sendDownUpKeyEvents(code)
    }

    private fun doEnter() {
        if (comp.isNotEmpty()) {
            commitRawComposing()
            return
        }
        val ei = currentInputEditorInfo
        if (ei != null) {
            val action = ei.imeOptions and EditorInfo.IME_MASK_ACTION
            val noAction = (ei.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
            if (!noAction && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
                currentInputConnection?.performEditorAction(action)
                return
            }
        }
        sendKey(KeyEvent.KEYCODE_ENTER)
    }

    private fun doBackspace() {
        if (comp.isNotEmpty()) {
            comp.setLength(comp.length - 1)
            updateComposing()
        } else {
            sendKey(KeyEvent.KEYCODE_DEL)
        }
    }

    private fun commitRawComposing() {
        if (comp.isEmpty()) return
        val s = comp.toString().replace("1", "")
        comp.setLength(0)
        commit(s)
        updateComposing()
    }

    // ---------- zhuyin composing ----------
    private fun rank(c: Char): Int = when {
        c in 'ㄅ'..'ㄙ' -> 0
        c in 'ㄧ'..'ㄩ' -> 1
        else -> 2
    }

    private fun parse(s: String): Parsed {
        val syl = ArrayList<String>()
        val tones = ArrayList<Char>()
        val raw = ArrayList<String>()
        val cur = StringBuilder()
        var rawCur = StringBuilder()
        var lastRank = -1
        for (c in s) {
            if (c == 'ˊ' || c == 'ˇ' || c == 'ˋ' || c == '˙' || c == '1') {
                if (cur.isNotEmpty()) {
                    syl.add(cur.toString())
                    tones.add(c)
                    rawCur.append(c)
                    raw.add(rawCur.toString())
                    cur.setLength(0)
                    rawCur = StringBuilder()
                }
                lastRank = -1
            } else {
                val r = rank(c)
                if (cur.isNotEmpty() && r <= lastRank) {
                    syl.add(cur.toString())
                    tones.add(' ')
                    raw.add(rawCur.toString())
                    cur.setLength(0)
                    rawCur = StringBuilder()
                }
                cur.append(c)
                rawCur.append(c)
                lastRank = r
            }
        }
        if (cur.isNotEmpty()) {
            syl.add(cur.toString())
            tones.add(' ')
            raw.add(rawCur.toString())
        }
        return Parsed(syl, tones, raw)
    }

    private var lastParsed: Parsed? = null

    private fun updateComposing() {
        if (!this::previewView.isInitialized) return
        previewView.text = comp.toString().replace("1", "")
        candBar.removeAllViews()
        candScroll.scrollTo(0, 0)
        if (comp.isEmpty()) {
            lastParsed = null
            curCands = emptyList()
            expandBtn.visibility = View.GONE
            if (candExpanded) {
                candExpanded = false
                expandBtn.text = "▾"
                buildBody()
            }
            return
        }
        val p = parse(comp.toString())
        lastParsed = p
        if (!Dict.loaded) {
            addCandView("詞庫載入中…", null)
            return
        }
        val list = ArrayList<Cand>(Dict.lookup(p.syl, p.tones, 200))
        val sentence = Dict.compose(p.syl, p.tones)
        if (sentence != null && sentence.length > 1) {
            var dup = false
            for (c in list) if (c.text == sentence) dup = true
            if (!dup) list.add(0, Cand(sentence, 0, p.syl.size, ""))
        }
        curCands = list
        expandBtn.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        for ((i, c) in list.withIndex()) {
            if (i >= 80) break
            addCandView(c.text, c)
        }
        if (candExpanded) buildBody()
    }

    private fun addCandView(text: String, c: Cand?) {
        val tv = label(text, 19f * fs(), theme.text)
        tv.setPadding(dp(12), 0, dp(12), 0)
        tv.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
        if (c != null) tv.setOnClickListener { pickCandidate(c) }
        candBar.addView(tv)
    }

    private fun candGrid(): View {
        val scroll = ScrollView(this)
        scroll.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowH() * 5)
        val grid = LinearLayout(this)
        grid.orientation = LinearLayout.VERTICAL
        val perRow = 5
        var i = 0
        while (i < curCands.size) {
            val r = LinearLayout(this)
            r.orientation = LinearLayout.HORIZONTAL
            r.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50))
            for (j in 0 until perRow) {
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                lp.setMargins(dp(2), dp(2), dp(2), dp(2))
                if (i + j < curCands.size) {
                    val c = curCands[i + j]
                    val tv = label(c.text, 18f * fs(), theme.text)
                    tv.background = keyBg(theme.key)
                    tv.layoutParams = lp
                    tv.maxLines = 1
                    tv.setOnClickListener {
                        fx(it)
                        pickCandidate(c)
                    }
                    r.addView(tv)
                } else {
                    val sp = View(this)
                    sp.layoutParams = lp
                    r.addView(sp)
                }
            }
            grid.addView(r)
            i += perRow
        }
        scroll.addView(grid)
        return scroll
    }

    private fun pickCandidate(c: Cand) {
        val p = lastParsed ?: return
        commitCjk(c.text)
        if (c.freq > 0) Dict.recordPick(applicationContext, c.text)
        if (candExpanded) {
            candExpanded = false
            expandBtn.text = "▾"
            buildBody()
        }
        val used = minOf(c.syllables, p.raw.size)
        val rest = StringBuilder()
        for (i in used until p.raw.size) rest.append(p.raw[i])
        comp.setLength(0)
        comp.append(rest)
        updateComposing()
    }

    private fun zhuyinKey(sym: String): TextView {
        return key(sym, 1f, false, 20f) {
            comp.append(sym)
            updateComposing()
        }
    }

    private fun spaceAction() {
        if (comp.isEmpty()) {
            commit(" ")
            return
        }
        val last = comp[comp.length - 1]
        val ended = last == 'ˊ' || last == 'ˇ' || last == 'ˋ' || last == '˙' || last == '1'
        if (ended) {
            val p = lastParsed
            if (p != null && candBar.childCount > 0) {
                candBar.getChildAt(0).performClick()
            } else {
                commitRawComposing()
            }
        } else {
            comp.append('1')
            updateComposing()
        }
    }

    private fun spaceKey(weight: Float): TextView {
        val k = key("空白 🎤", weight, false, 15f) { spaceAction() }
        k.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            startVoice()
            true
        }
        return k
    }

    private fun backspaceKey(weight: Float): TextView {
        val k = key("⌫", weight, true, 18f) { }
        repeatable(k) { doBackspace() }
        return k
    }

    private fun zhuyinKeyboard(): View {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val r1 = "ㄅㄉˇˋㄓˊ˙ㄚㄞㄢ"
        val r2 = "ㄆㄊㄍㄐㄔㄗㄧㄛㄟㄣ"
        val r3 = "ㄇㄋㄎㄑㄕㄘㄨㄜㄠㄤ"
        val r4 = "ㄈㄌㄏㄒㄖㄙㄩㄝㄡㄥ"
        for (line in listOf(r1, r2, r3)) {
            val r = row()
            for (ch in line) r.addView(zhuyinKey(ch.toString()))
            col.addView(r)
        }
        val rr4 = row()
        for (ch in r4) rr4.addView(zhuyinKey(ch.toString()))
        rr4.addView(backspaceKey(1.4f))
        col.addView(rr4)
        col.addView(row(
            key("符", 1.2f, true, 16f) { symPage = 0; switchMode(Mode.SYMBOL) },
            key("123", 1.2f, true, 15f) { symPage = 1; switchMode(Mode.SYMBOL) },
            key("中/英", 1.2f, true, 14f) { switchMode(Mode.ENGLISH) },
            commaKey(1.1f),
            spaceKey(3f),
            key("儿", 1f, false, 19f) { comp.append("ㄦ"); updateComposing() },
            key("↵", 1.3f, true, 18f) { doEnter() }
        ))
        return col
    }

    // ---------- english ----------
    private fun letterKey(ch: String, hint: String? = null): TextView {
        val shown = if (shift) ch.uppercase() else ch
        val k = key(shown, 1f, false, 20f) { }
        k.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            commit(if (shift) ch.uppercase() else ch)
            if (shift) {
                shift = false
                buildBody()
            }
        }
        if (hint != null) {
            k.setOnLongClickListener {
                fx(it)
                commit(hint)
                true
            }
        }
        return k
    }

    private fun englishKeyboard(): View {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val r1 = row()
        for ((idx, ch) in "qwertyuiop".withIndex()) r1.addView(letterKey(ch.toString(), ((idx + 1) % 10).toString()))
        col.addView(r1)
        val r2 = row()
        for (ch in "asdfghjkl") r2.addView(letterKey(ch.toString()))
        col.addView(r2)
        val r3 = row()
        r3.addView(key(if (shift) "⇧" else "⇪", 1.4f, true, 18f) {
            shift = !shift
            buildBody()
        })
        for (ch in "zxcvbnm") r3.addView(letterKey(ch.toString()))
        r3.addView(backspaceKey(1.4f))
        col.addView(r3)
        col.addView(row(
            key("123", 1.3f, true, 15f) { switchMode(Mode.SYMBOL) },
            key(",", 1f, true, 18f) { commit(",") },
            key("空格", 4f, false, 15f) { commit(" ") }.also {
                it.setOnLongClickListener { v ->
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    startVoice()
                    true
                }
            },
            key(".", 1f, true, 18f) { commit(".") },
            key("↵", 1.3f, true, 18f) { doEnter() }
        ))
        return col
    }

    // ---------- symbols ----------
    private fun symbolKeyboard(): View {
        if (symPage == 1) return numPad()
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val lines = listOf(
            "1234567890",
            "@#$%&*-+=/",
            "()「」『』【】《》",
            "~…—_:;\"'<>",
            "，。？！、．：；（）"
        )
        for (line in lines) {
            val r = row()
            for (ch in line) {
                val s = ch.toString()
                r.addView(key(s, 1f, false, 19f) { commit(s) })
            }
            col.addView(r)
        }
        col.addView(row(
            key("注音", 1.4f, true, 15f) { switchMode(Mode.ZHUYIN) },
            key("EN", 1.2f, true, 15f) { switchMode(Mode.ENGLISH) },
            key("空白", 4f, false, 15f) { commit(" ") },
            backspaceKey(1.4f),
            key("↵", 1.4f, true, 18f) { doEnter() }
        ))
        return col
    }

    // ---------- emoji ----------
    private fun emojiPanel(): View {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val tabScroll = HorizontalScrollView(this)
        tabScroll.isHorizontalScrollBarEnabled = false
        val tabs = LinearLayout(this)
        tabs.orientation = LinearLayout.HORIZONTAL
        for ((i, cat) in EmojiData.categories.withIndex()) {
            val tv = label(cat.first, 18f, if (i == emojiCat) theme.accent else theme.text)
            tv.setPadding(dp(14), 0, dp(14), 0)
            tv.background = bg(if (i == emojiCat) theme.keyAlt else theme.bg)
            tv.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
            tv.setOnClickListener {
                emojiCat = i
                buildBody()
            }
            tabs.addView(tv)
        }
        tabScroll.addView(tabs)
        tabScroll.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40))
        col.addView(tabScroll)

        val items = EmojiData.categories[emojiCat].second
        val textual = items.isNotEmpty() && items[0].length > 2
        val perRow = if (textual) 4 else 8
        val scroll = ScrollView(this)
        scroll.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46 * 4 - 40 + 46))
        val grid = LinearLayout(this)
        grid.orientation = LinearLayout.VERTICAL
        var i = 0
        while (i < items.size) {
            val r = LinearLayout(this)
            r.orientation = LinearLayout.HORIZONTAL
            r.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(if (textual) 44 else 46))
            for (j in 0 until perRow) {
                if (i + j < items.size) {
                    val s = items[i + j]
                    val tv = label(s, if (textual) 14f else 24f, theme.text)
                    tv.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                    tv.setOnClickListener {
                        it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        commit(s)
                    }
                    r.addView(tv)
                } else {
                    val sp = View(this)
                    sp.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                    r.addView(sp)
                }
            }
            grid.addView(r)
            i += perRow
        }
        scroll.addView(grid)
        col.addView(scroll)
        col.addView(row(
            key("注音", 1.5f, true, 15f) { switchMode(Mode.ZHUYIN) },
            key("空白", 4f, false, 15f) { commit(" ") },
            backspaceKey(1.5f)
        ))
        return col
    }

    // ---------- handwriting ----------
    private fun handPanel(): View {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val hw = HandwriteView(this)
        hw.setInkColor(theme.text)
        hw.background = bg(theme.key)
        hw.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46 * 4 - 8))
        (hw.layoutParams as LinearLayout.LayoutParams).setMargins(dp(4), dp(4), dp(4), dp(4))
        hwView = hw
        hw.onIdle = { recognizeInk() }
        col.addView(hw)
        col.addView(row(
            key("注音", 1.4f, true, 15f) { switchMode(Mode.ZHUYIN) },
            key("清除", 1.2f, true, 15f) { hw.clear(); showHint("") },
            key("下載模型", 1.6f, true, 14f) {
                showHint("準備手寫模型…")
                Handwriting.download { _, msg -> ui.post { showHint(msg) } }
            },
            key("空白", 2f, false, 15f) { commit(" ") },
            backspaceKey(1.2f),
            key("↵", 1.2f, true, 18f) { doEnter() }
        ))
        Handwriting.download { ok, msg -> ui.post { if (!ok) showHint(msg) } }
        return col
    }

    private fun showHint(s: String) {
        if (!this::candBar.isInitialized) return
        candBar.removeAllViews()
        if (s.isNotEmpty()) addCandView(s, null)
    }

    private fun recognizeInk() {
        val hw = hwView ?: return
        if (hw.strokes.isEmpty()) return
        val copy = ArrayList<List<HandwriteView.Pt>>()
        for (s in hw.strokes) copy.add(ArrayList(s))
        Handwriting.recognize(copy, { list ->
            ui.post {
                candBar.removeAllViews()
                for (t in list) {
                    val tv = label(t, 21f, theme.text)
                    tv.setPadding(dp(12), 0, dp(12), 0)
                    tv.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    tv.setOnClickListener {
                        commitCjk(t)
                        hwView?.clear()
                        candBar.removeAllViews()
                    }
                    candBar.addView(tv)
                }
            }
        }, { msg -> ui.post { showHint(msg) } })
    }

    // ---------- settings / tools ----------
    private val heightScales = floatArrayOf(0.8f, 1f, 1.15f, 1.3f)
    private val fontScales = floatArrayOf(0.85f, 1f, 1.2f, 1.4f)
    private val sizeNames = arrayOf("小", "標準", "大", "特大")
    private var oneHand = 0
    private var heightIdx = 1
    private var fontIdx = 1
    private var night = false
    private var game = false
    private var clickSound = false
    private var symPage = 0
    private val clipItems = ArrayList<String>()
    private val tbHidden = HashSet<String>()

    private fun rowH(): Int {
        var sc = heightScales[heightIdx]
        if (game) sc *= 0.8f
        return dp((46 * sc).toInt())
    }

    private fun fs(): Float = fontScales[fontIdx]

    private fun curTheme(): Theme = if (night) Themes.all[1] else Themes.current(this)

    private fun fx(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (clickSound) v.playSoundEffect(android.view.SoundEffectConstants.CLICK)
    }

    private fun loadSettings() {
        val p = getSharedPreferences("ime_prefs", MODE_PRIVATE)
        simplified = p.getBoolean("simplified", false)
        oneHand = p.getInt("onehand", 0)
        heightIdx = p.getInt("heightIdx", 1).coerceIn(0, heightScales.size - 1)
        fontIdx = p.getInt("fontIdx", 1).coerceIn(0, fontScales.size - 1)
        night = p.getBoolean("night", false)
        game = p.getBoolean("game", false)
        clickSound = p.getBoolean("click", false)
        tbHidden.clear()
        val set = p.getStringSet("tb_hidden", null)
        if (set != null) tbHidden.addAll(set)
    }

    private fun saveSettings() {
        getSharedPreferences("ime_prefs", MODE_PRIVATE).edit()
            .putBoolean("simplified", simplified)
            .putInt("onehand", oneHand)
            .putInt("heightIdx", heightIdx)
            .putInt("fontIdx", fontIdx)
            .putBoolean("night", night)
            .putBoolean("game", game)
            .putBoolean("click", clickSound)
            .putStringSet("tb_hidden", HashSet(tbHidden))
            .apply()
    }

    private fun applyAndRebuild() {
        saveSettings()
        setInputView(buildRoot())
    }

    private fun addClip(cm: ClipboardManager) {
        try {
            val c = cm.primaryClip ?: return
            if (c.itemCount == 0) return
            val t = c.getItemAt(0).coerceToText(this)?.toString() ?: return
            if (t.isBlank()) return
            clipItems.remove(t)
            clipItems.add(0, t)
            while (clipItems.size > 30) clipItems.removeAt(clipItems.size - 1)
        } catch (e: Throwable) {
        }
    }

    private fun commaKey(w: Float): TextView {
        val k = key("，。", w, true, 17f) { commit("，") }
        k.setOnLongClickListener {
            fx(it)
            commit("。")
            true
        }
        return k
    }

    private fun numPad(): View {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        fun nk(s: String): TextView = key(s, 1f, false, 24f) { commit(s) }
        col.addView(row(nk("1"), nk("2"), nk("3"), backspaceKey(1f)))
        col.addView(row(nk("4"), nk("5"), nk("6"), nk(".")))
        col.addView(row(nk("7"), nk("8"), nk("9"), nk("-")))
        col.addView(row(
            key("注音", 1f, true, 15f) { switchMode(Mode.ZHUYIN) },
            nk("0"),
            key("空白", 1f, false, 15f) { commit(" ") },
            key("↵", 1f, true, 18f) { doEnter() }
        ))
        return col
    }

    private fun item(t: String, f: () -> Unit): Pair<String, () -> Unit> = Pair(t, f)

    private fun gridPanel(items: List<Pair<String, () -> Unit>>, perRow: Int, backTo: Mode, textSp: Float): View {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val scroll = ScrollView(this)
        scroll.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowH() * 4)
        val grid = LinearLayout(this)
        grid.orientation = LinearLayout.VERTICAL
        var i = 0
        while (i < items.size) {
            val r = LinearLayout(this)
            r.orientation = LinearLayout.HORIZONTAL
            r.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52))
            for (j in 0 until perRow) {
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                lp.setMargins(dp(3), dp(3), dp(3), dp(3))
                if (i + j < items.size) {
                    val entry = items[i + j]
                    val tv = label(entry.first, textSp, theme.text)
                    tv.background = bg(theme.key)
                    tv.layoutParams = lp
                    tv.setOnClickListener {
                        fx(it)
                        entry.second()
                    }
                    r.addView(tv)
                } else {
                    val sp = View(this)
                    sp.layoutParams = lp
                    r.addView(sp)
                }
            }
            grid.addView(r)
            i += perRow
        }
        scroll.addView(grid)
        col.addView(scroll)
        col.addView(row(
            key("返回", 1.5f, true, 15f) { switchMode(backTo) },
            key("空白", 4f, false, 15f) { commit(" ") },
            backspaceKey(1.5f)
        ))
        return col
    }

    private fun onOff(b: Boolean): String = if (b) "開" else "關"

    private fun toolsPanel(): View {
        val items = ArrayList<Pair<String, () -> Unit>>()
        items.add(item("✏ 文字編輯") { switchMode(Mode.EDIT) })
        items.add(item("📋 剪貼簿") { switchMode(Mode.CLIP) })
        items.add(item("🖐 單手模式：" + arrayOf("關", "靠左", "靠右")[oneHand]) {
            oneHand = (oneHand + 1) % 3
            applyAndRebuild()
        })
        items.add(item("↕ 鍵盤高度：" + sizeNames[heightIdx]) {
            heightIdx = (heightIdx + 1) % heightScales.size
            applyAndRebuild()
        })
        items.add(item("Aa 字體：" + sizeNames[fontIdx]) {
            fontIdx = (fontIdx + 1) % fontScales.size
            applyAndRebuild()
        })
        items.add(item("🎮 遊戲鍵盤：" + onOff(game)) {
            game = !game
            applyAndRebuild()
        })
        items.add(item("⌨ 按鍵音：" + onOff(clickSound)) {
            clickSound = !clickSound
            applyAndRebuild()
        })
        items.add(item("🌙 夜間模式：" + onOff(night)) {
            night = !night
            applyAndRebuild()
        })
        items.add(item("🧩 定制工具欄") { switchMode(Mode.TBSET) })
        items.add(item("🧹 清除詞庫學習") {
            Dict.clearLearn(applicationContext)
            toast("已清除學習記錄")
        })
        items.add(item("🎨 切換主題") { cycleTheme() })
        items.add(item("⚙ 切換輸入法") { pickIme() })
        return gridPanel(items, 3, Mode.ZHUYIN, 14f * fs())
    }

    private fun clipPanel(): View {
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            addClip(cm)
        } catch (e: Throwable) {
        }
        val items = ArrayList<Pair<String, () -> Unit>>()
        items.add(item("🗑 清空") {
            clipItems.clear()
            buildBody()
        })
        for (t in clipItems) {
            val shown = if (t.length > 16) t.substring(0, 16) + "…" else t
            items.add(item(shown.replace("\n", " ")) { commit(t) })
        }
        return gridPanel(items, 2, Mode.TOOLS, 14f * fs())
    }

    private fun ctx(id: Int) {
        currentInputConnection?.performContextMenuAction(id)
    }

    private fun editPanel(): View {
        val items = ArrayList<Pair<String, () -> Unit>>()
        items.add(item("↑") { sendKey(KeyEvent.KEYCODE_DPAD_UP) })
        items.add(item("↓") { sendKey(KeyEvent.KEYCODE_DPAD_DOWN) })
        items.add(item("←") { sendKey(KeyEvent.KEYCODE_DPAD_LEFT) })
        items.add(item("→") { sendKey(KeyEvent.KEYCODE_DPAD_RIGHT) })
        items.add(item("行首") { sendKey(KeyEvent.KEYCODE_MOVE_HOME) })
        items.add(item("行尾") { sendKey(KeyEvent.KEYCODE_MOVE_END) })
        items.add(item("全選") { ctx(android.R.id.selectAll) })
        items.add(item("複製") { ctx(android.R.id.copy) })
        items.add(item("剪下") { ctx(android.R.id.cut) })
        items.add(item("貼上") { ctx(android.R.id.paste) })
        items.add(item("刪除") { sendKey(KeyEvent.KEYCODE_DEL) })
        items.add(item("換行") { sendKey(KeyEvent.KEYCODE_ENTER) })
        return gridPanel(items, 4, Mode.TOOLS, 17f * fs())
    }

    private fun tbSetPanel(): View {
        val items = ArrayList<Pair<String, () -> Unit>>()
        for (p in tbItems) {
            val on = !tbHidden.contains(p.first)
            items.add(item((if (on) "✔ " else "✘ ") + p.second) {
                if (on) tbHidden.add(p.first) else tbHidden.remove(p.first)
                saveSettings()
                buildToolbar()
                buildBody()
            })
        }
        return gridPanel(items, 3, Mode.TOOLS, 14f * fs())
    }

    // ---------- voice ----------
    private fun startVoice() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("請先在「注音輸入法」App 內授權麥克風")
            val i = Intent(this, MainActivity::class.java)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("此手機沒有可用的語音辨識服務")
            return
        }
        stopVoice()
        try {
            val r = SpeechRecognizer.createSpeechRecognizer(this)
            recognizer = r
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { previewView.text = "🎤 請說話…" }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { previewView.text = "辨識中…" }
                override fun onError(error: Int) {
                    previewView.text = ""
                    toast("語音辨識失敗（$error）")
                    stopVoice()
                }
                override fun onResults(results: Bundle?) {
                    previewView.text = ""
                    val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    if (list != null && list.isNotEmpty()) {
                        if (mode == Mode.ENGLISH) commit(list[0]) else commitCjk(list[0])
                    }
                    stopVoice()
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val list = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    if (list != null && list.isNotEmpty()) previewView.text = list[0]
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (mode == Mode.ENGLISH) "en-US" else "zh-TW")
            i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            r.startListening(i)
        } catch (t: Throwable) {
            toast("無法啟動語音輸入")
            stopVoice()
        }
    }

    private fun stopVoice() {
        val r = recognizer
        recognizer = null
        if (r != null) {
            try {
                r.cancel()
                r.destroy()
            } catch (t: Throwable) {
            }
        }
    }
}
