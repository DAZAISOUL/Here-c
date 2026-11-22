package com.here.audiobridge

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/** منتقي تطبيقات بأيقونات وبحث؛ يضع المستخدَمة مؤخرًا في الأعلى. */
object AppPicker {

    class Item(val pkg: String, val label: String, val icon: Drawable)

    private const val KEY_RECENT = "recent_apps"

    fun loadApps(ctx: Context): List<Item> {
        val pm = ctx.packageManager
        val recent = ctx.getSharedPreferences("audiobridge", Context.MODE_PRIVATE)
            .getString(KEY_RECENT, "")!!.split(",").filter { it.isNotBlank() }
        return pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        )
            .filter { it.activityInfo.packageName != ctx.packageName }
            .distinctBy { it.activityInfo.packageName }
            .map { Item(it.activityInfo.packageName, it.loadLabel(pm).toString(), it.loadIcon(pm)) }
            .sortedWith(
                compareBy<Item> { val i = recent.indexOf(it.pkg); if (i < 0) Int.MAX_VALUE else i }
                    .thenBy { it.label.lowercase() }
            )
    }

    fun remember(ctx: Context, pkg: String) {
        val sp = ctx.getSharedPreferences("audiobridge", Context.MODE_PRIVATE)
        val list = sp.getString(KEY_RECENT, "")!!.split(",").filter { it.isNotBlank() && it != pkg }
        sp.edit().putString(KEY_RECENT, (listOf(pkg) + list).take(12).joinToString(",")).apply()
    }

    fun label(ctx: Context, pkg: String): String = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        pkg
    }

    fun icon(ctx: Context, pkg: String): Drawable? = try {
        ctx.packageManager.getApplicationIcon(pkg)
    } catch (_: Exception) {
        null
    }

    fun pick(activity: Activity, title: String, onPick: (String) -> Unit) {
        val all = loadApps(activity)
        val shown = ArrayList(all)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()

        val adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(i: Int) = shown[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, convert: View?, parent: ViewGroup?): View {
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(d(12), d(8), d(12), d(8))
                }
                row.addView(ImageView(activity).apply {
                    setImageDrawable(shown[i].icon)
                    layoutParams = LinearLayout.LayoutParams(d(40), d(40))
                })
                row.addView(TextView(activity).apply {
                    text = shown[i].label
                    textSize = 16f
                    setTextColor(Color.WHITE)
                    setPadding(d(14), 0, d(14), 0)
                })
                return row
            }
        }

        val list = ListView(activity).apply { this.adapter = adapter; divider = null }
        val search = EditText(activity).apply {
            hint = "ابحث عن تطبيق…"
            setHintTextColor(0xFF8B97AD.toInt())
            setTextColor(Color.WHITE)
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString()?.trim()?.lowercase().orEmpty()
                    shown.clear()
                    shown.addAll(all.filter { q.isEmpty() || it.label.lowercase().contains(q) })
                    adapter.notifyDataSetChanged()
                }
            })
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(12), d(8), d(12), d(8))
            background = GradientDrawable().apply { setColor(0xFF111827.toInt()); cornerRadius = d(18).toFloat() }
            addView(search)
            addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(420)))
        }
        val dialog = AlertDialog.Builder(activity).setTitle(title).setView(box).create()
        list.setOnItemClickListener { _, _, i, _ ->
            val pkg = shown[i].pkg
            remember(activity, pkg)
            dialog.dismiss()
            onPick(pkg)
        }
        dialog.show()
    }
}
