package com.kfg.mouse

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var status: TextView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun shape(vararg colors: Int) = GradientDrawable().apply {
        if (colors.size == 1) setColor(colors[0]) else {
            this.colors = colors
            orientation = GradientDrawable.Orientation.LEFT_RIGHT
        }
        cornerRadius = dp(16).toFloat()
    }

    private fun label(value: String, size: Float, color: String) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(Color.parseColor(color))
        gravity = Gravity.CENTER
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun field(hintText: String, value: String, secret: Boolean) = EditText(this).apply {
        hint = hintText
        setText(value)
        textSize = 14f
        setTextColor(Color.WHITE)
        setHintTextColor(Color.parseColor("#64748B"))
        background = shape(Color.parseColor("#0F172A"))
        setPadding(dp(14), dp(12), dp(14), dp(12))
        inputType = InputType.TYPE_CLASS_TEXT or
            (if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
    }

    private fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = value
        isAllCaps = false
        textSize = 16f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(Color.WHITE)
        background = shape(Color.parseColor("#2563EB"), Color.parseColor("#7C3AED"))
        layoutParams = LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(12) }
        setOnClickListener { action() }
    }

    private fun card(title: String, vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(Color.parseColor("#1E293B"))
        setPadding(dp(16), dp(14), dp(16), dp(16))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) }
        addView(label(title, 17f, "#38BDF8"))
        views.forEach { addView(it) }
    }

    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_LONG).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#0B1120")
        val prefs = getSharedPreferences("kfg_prefs", MODE_PRIVATE)
        val stored = prefs.getString("api_key", "") ?: ""
        val cfg = if (stored.startsWith("{")) JSONObject(stored) else JSONObject().put("key", stored)

        val key = field("مفتاح API", cfg.optString("key"), true)
        val model = field("اسم النموذج", prefs.getString("model", "gemini-flash-lite-latest") ?: "", false)
        val url = field("رابط API (للشركات الأخرى فقط)", cfg.optString("url"), false)
        val mKey = field("مفتاح المدير (اختياري)", cfg.optString("mkey"), true)
        val mModel = field("نموذج المدير", cfg.optString("mmodel"), false)
        val mUrl = field("رابط API للمدير (عند الحاجة)", cfg.optString("murl"), false)

        val arabic = RadioButton(this).apply { id = View.generateViewId(); text = "العربية"; setTextColor(Color.WHITE) }
        val english = RadioButton(this).apply { id = View.generateViewId(); text = "English"; setTextColor(Color.WHITE) }
        val lang = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            gravity = Gravity.CENTER
            addView(arabic)
            addView(english)
            check(if (prefs.getString("voice_lang", "ar-SA") == "en-US") english.id else arabic.id)
        }

        val save = button("💾 حفظ") {
            val main = key.text.toString().trim()
            val manager = mKey.text.toString().trim()
            val urls = listOf(url, mUrl).map { it.text.toString().trim() }
            if (main.isEmpty() || model.text.toString().trim().isEmpty()) {
                toast("أدخل المفتاح واسم النموذج")
            } else if (manager.isNotEmpty() && mModel.text.toString().trim().isEmpty()) {
                toast("أدخل نموذج المدير")
            } else if (urls.any { it.isNotEmpty() && !it.startsWith("https://") }) {
                toast("الرابط يجب أن يبدأ بـ https://")
            } else {
                val data = JSONObject()
                    .put("key", main)
                    .put("url", urls[0])
                    .put("mkey", manager)
                    .put("mmodel", mModel.text.toString().trim())
                    .put("murl", urls[1])
                prefs.edit()
                    .putString("api_key", data.toString())
                    .putString("model", model.text.toString().trim())
                    .putString("voice_lang", if (lang.checkedRadioButtonId == english.id) "en-US" else "ar-SA")
                    .apply()
                toast("تم الحفظ ✅")
            }
        }

        status = label("", 15f, "#E2E8F0")

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(24), dp(18), dp(32))
            addView(label("KFG ماوس", 32f, "#FFFFFF").apply { setTypeface(typeface, Typeface.BOLD) })
            addView(label("مساعدك الذكي للتحكم بالجوال", 14f, "#94A3B8"))
            addView(status)
            addView(card("🤖 النموذج المنفذ", key, model, url))
            addView(card("👔 المدير", label("يخطط للمهمة قبل التنفيذ", 13f, "#94A3B8"), mKey, mModel, mUrl))
            addView(card("🎙️ لغة الصوت", lang))
            addView(save)
            addView(card("🔐 الصلاحيات",
                button("السماح بالمايكروفون") {
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
                },
                button("تفعيل خدمة الماوس") {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            ))
        }

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0B1120"))
            addView(page)
        })
    }

    override fun onResume() {
        super.onResume()
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        status.text = if (enabled.contains("$packageName/")) "🟢 الخدمة مفعلة" else "🔴 الخدمة غير مفعلة"
    }
}
// END
