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
import android.view.ViewGroup
import android.widget.*
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var status: TextView

    private val cream = Color.parseColor("#FAF9F5")
    private val ink = Color.parseColor("#1F1E1D")
    private val gray = Color.parseColor("#73726C")
    private val orange = Color.parseColor("#D97757")
    private val line = Color.parseColor("#E5E2D9")
    private val thin = Typeface.create("sans-serif-light", Typeface.NORMAL)

    private val providers = listOf(
        "auto" to "تلقائي (حسب المفتاح)",
        "gemini" to "Google Gemini",
        "openrouter" to "OpenRouter",
        "openai" to "OpenAI",
        "claude" to "Anthropic Claude",
        "groq" to "Groq",
        "deepseek" to "DeepSeek",
        "mistral" to "Mistral",
        "xai" to "xAI Grok",
        "together" to "Together",
        "cohere" to "Cohere",
        "custom" to "شركة أخرى (رابط مخصص)"
    )

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun shape(color: Int, border: Int = color) = GradientDrawable().apply {
        setColor(color)
        setStroke(dp(1), border)
        cornerRadius = dp(18).toFloat()
    }

    private fun label(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value
        textSize = size
        typeface = thin
        setTextColor(color)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun field(hintText: String, value: String, secret: Boolean = false) = EditText(this).apply {
        hint = hintText
        inputType = InputType.TYPE_CLASS_TEXT or
            (if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        setText(value)
        textSize = 15f
        typeface = thin
        setTextColor(ink)
        setHintTextColor(gray)
        background = shape(cream, line)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
    }

    private fun picker(selected: String) = Spinner(this).apply {
        val names = providers.map { it.second }
        adapter = object : ArrayAdapter<String>(this@MainActivity, android.R.layout.simple_spinner_item, names) {
            private fun paint(v: View): View {
                (v as TextView).setTextColor(ink)
                v.setBackgroundColor(Color.WHITE)
                v.setPadding(dp(12), dp(12), dp(12), dp(12))
                return v
            }

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                paint(super.getView(position, convertView, parent))

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
                paint(super.getView(position, convertView, parent))
        }
        setSelection(providers.indexOfFirst { it.first == selected }.coerceAtLeast(0))
    }

    private fun button(value: String, filled: Boolean, action: () -> Unit) = Button(this).apply {
        text = value
        isAllCaps = false
        textSize = 16f
        typeface = thin
        stateListAnimator = null
        setTextColor(if (filled) Color.WHITE else orange)
        background = if (filled) shape(orange) else shape(Color.WHITE, orange)
        layoutParams = LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(12) }
        setOnClickListener { action() }
    }

    private fun card(title: String, vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(Color.WHITE, line)
        setPadding(dp(16), dp(14), dp(16), dp(16))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) }
        addView(label(title, 18f, ink))
        views.forEach { addView(it) }
    }

    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_LONG).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = cream
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        val prefs = getSharedPreferences("kfg_prefs", MODE_PRIVATE)
        val stored = prefs.getString("api_key", "") ?: ""
        val cfg = if (stored.startsWith("{")) JSONObject(stored) else JSONObject().put("key", stored)

        val company = picker(cfg.optString("provider", "auto"))
        val key = field("مفتاح API", cfg.optString("key"), true)
        val model = field("Model ID", prefs.getString("model", "gemini-flash-lite-latest") ?: "")
        val url = field("Base URL (للشركة المخصصة)", cfg.optString("url"))
        val max = field("max_tokens", cfg.optInt("max", 4096).toString()).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val commands = field("مثال: صباحي = افتح الطقس ثم افتح المنبه", "").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            gravity = Gravity.TOP
            setText(cfg.optString("cmds"))
        }
        val screen = Switch(this).apply {
            text = "السماح بإرسال صورة الشاشة (أدق)"
            typeface = thin
            setTextColor(ink)
            isChecked = cfg.optBoolean("screen", true)
        }

        val arabic = RadioButton(this).apply { id = View.generateViewId(); text = "العربية"; setTextColor(ink) }
        val english = RadioButton(this).apply { id = View.generateViewId(); text = "English"; setTextColor(ink) }
        val lang = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            addView(arabic)
            addView(english)
            check(if (prefs.getString("voice_lang", "ar-SA") == "en-US") english.id else arabic.id)
        }

        val save = button("حفظ", true) {
            val main = key.text.toString().trim()
            val name = model.text.toString().trim()
            val link = url.text.toString().trim()
            val chosen = providers[company.selectedItemPosition].first
            if (main.isEmpty() || name.isEmpty()) {
                toast("أدخل المفتاح واسم النموذج")
            } else if (chosen == "custom" && link.isEmpty()) {
                toast("أدخل رابط الشركة")
            } else if (link.isNotEmpty() && !link.startsWith("https://")) {
                toast("الرابط يجب أن يبدأ بـ https://")
            } else {
                val tokens = (max.text.toString().toIntOrNull() ?: 4096).coerceIn(256, 65536)
                max.setText(tokens.toString())
                val data = JSONObject()
                    .put("provider", chosen)
                    .put("key", main)
                    .put("url", link)
                    .put("max", tokens)
                    .put("cmds", commands.text.toString().trim())
                    .put("screen", screen.isChecked)
                prefs.edit()
                    .putString("api_key", data.toString())
                    .putString("model", name)
                    .putString("voice_lang", if (lang.checkedRadioButtonId == english.id) "en-US" else "ar-SA")
                    .apply()
                toast("تم الحفظ ✅")
            }
        }

        status = label("", 14f, gray)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(28), dp(20), dp(32))
            addView(label("✳ KFG ماوس", 32f, orange))
            addView(label("كيف أساعدك اليوم؟", 20f, ink))
            addView(status)
            addView(card("النموذج", company, key, model, url,
                label("الحد الأقصى للرد (max_tokens)", 13f, gray), max))
            addView(card("أوامري المخصصة", label("أمر في كل سطر: الاسم = ماذا يفعل", 13f, gray), commands))
            addView(card("الخصوصية والصوت", screen, label("نصوص الشاشة تُرسل للنموذج في كل الأحوال", 12f, gray), lang))
            addView(save)
            addView(card("الصلاحيات",
                button("السماح بالمايكروفون", false) {
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
                },
                button("تفعيل خدمة الماوس", false) {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            ))
        }

        setContentView(ScrollView(this).apply {
            setBackgroundColor(cream)
            addView(page)
        })
    }

    override fun onResume() {
        super.onResume()
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        status.text = if (enabled.contains("$packageName/")) "● الخدمة مفعلة" else "○ الخدمة غير مفعلة"
    }
}
// END
