package com.often.zhuyin

import android.content.Context
import android.graphics.Color

class Theme(
    val name: String,
    val bg: Int,
    val key: Int,
    val keyAlt: Int,
    val text: Int,
    val accent: Int
)

object Themes {
    val all = listOf(
        Theme("淺色", Color.parseColor("#E8EAED"), Color.WHITE, Color.parseColor("#C9CDD3"), Color.parseColor("#202124"), Color.parseColor("#1A73E8")),
        Theme("深色", Color.parseColor("#1E1F22"), Color.parseColor("#3A3C41"), Color.parseColor("#2A2C30"), Color.parseColor("#ECECEC"), Color.parseColor("#8AB4F8")),
        Theme("櫻花粉", Color.parseColor("#FCE4EC"), Color.WHITE, Color.parseColor("#F8BBD0"), Color.parseColor("#4A2A35"), Color.parseColor("#D81B60")),
        Theme("森林綠", Color.parseColor("#E3EEE4"), Color.WHITE, Color.parseColor("#B7D3BA"), Color.parseColor("#1E3A24"), Color.parseColor("#2E7D32")),
        Theme("海洋藍", Color.parseColor("#DCEBF7"), Color.WHITE, Color.parseColor("#A9CBE8"), Color.parseColor("#12304A"), Color.parseColor("#0277BD")),
        Theme("純黑", Color.BLACK, Color.parseColor("#26262A"), Color.parseColor("#141416"), Color.parseColor("#F2F2F2"), Color.parseColor("#FFB74D"))
    )

    private const val PREF = "ime_prefs"

    fun index(ctx: Context): Int {
        val i = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt("theme", 0)
        return if (i in all.indices) i else 0
    }

    fun set(ctx: Context, i: Int) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putInt("theme", i).apply()
    }

    fun current(ctx: Context): Theme = all[index(ctx)]
}
