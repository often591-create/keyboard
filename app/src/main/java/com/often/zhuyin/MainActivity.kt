package com.often.zhuyin

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var themeInfo: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(pad, pad * 2, pad, pad)

        val title = TextView(this)
        title.text = "注音輸入法"
        title.textSize = 26f
        title.setTextColor(Color.BLACK)
        col.addView(title)

        val tip = TextView(this)
        tip.text = "依序點下面三個按鈕完成設定。長按空白鍵可語音輸入。"
        tip.setPadding(0, pad / 2, 0, pad / 2)
        col.addView(tip)

        col.addView(btn("1. 啟用輸入法") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        })
        col.addView(btn("2. 切換成注音輸入法") {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        })
        col.addView(btn("3. 授權麥克風（語音輸入）") {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "已經授權", Toast.LENGTH_SHORT).show()
            } else {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            }
        })
        col.addView(btn("下載手寫模型（需要網路，只需一次）") {
            Toast.makeText(this, "開始下載…", Toast.LENGTH_SHORT).show()
            Handwriting.download { _, msg ->
                runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
            }
        })

        themeInfo = TextView(this)
        themeInfo.setPadding(0, pad, 0, pad / 2)
        themeInfo.textSize = 16f
        col.addView(themeInfo)
        refreshThemeInfo()
        for ((i, t) in Themes.all.withIndex()) {
            col.addView(btn("主題：" + t.name) {
                Themes.set(this, i)
                refreshThemeInfo()
                Toast.makeText(this, "已套用，重新叫出鍵盤生效", Toast.LENGTH_SHORT).show()
            })
        }

        val test = EditText(this)
        test.hint = "在這裡試打字"
        test.gravity = Gravity.TOP
        test.minLines = 3
        col.addView(test, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val sv = ScrollView(this)
        sv.addView(col)
        setContentView(sv)
    }

    private fun refreshThemeInfo() {
        themeInfo.text = "目前主題：" + Themes.current(this).name
    }

    private fun btn(text: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = text
        b.setOnClickListener { onClick() }
        return b
    }
}
