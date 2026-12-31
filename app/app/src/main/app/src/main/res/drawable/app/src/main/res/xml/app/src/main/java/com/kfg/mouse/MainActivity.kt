package com.kfg.mouse

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.*

class MainActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var apiKeyInput: EditText
    private lateinit var modelInput: EditText
    private lateinit var langSpinner: Spinner

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("kfg_prefs", Context.MODE_PRIVATE)

        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 40)
            setBackgroundColor(Color.parseColor("#0F172A"))
        }

        val title = TextView(this).apply {
            text = "KFG ماوس - التحكم الذكي"
            textSize = 22f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 24)
        }

        statusText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 0, 0, 24)
        }

        val apiLabel = label("مفتاح Gemini API (من Google AI Studio):")
        apiKeyInput = EditText(this).apply {
            hint = "AIza..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.getString("api_key", ""))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setBackgroundColor(Color.parseColor("#1E293B"))
            setPadding(24, 24, 24, 24)
        }

        val modelLabel = label("النموذج السحابي:")
        modelInput = EditText(this).apply {
            setText(prefs.getString("model", "gemini-2.5-flash"))
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1E293B"))
            setPadding(24, 24, 24, 24)
        }

        val langLabel = label("لغة الأوامر الصوتية:")
        langSpinner = Spinner(this).apply {
            val items = arrayOf("العربية (ar-SA)", "الإنجليزية (en-US)")
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
            setSelection(if (prefs.getString("voice_lang", "ar-SA") == "en-US") 1 else 0)
            setBackgroundColor(Color.parseColor("#E2E8F0"))
        }

        val saveBtn = button("حفظ الإعدادات", "#0284C7") {
            prefs.edit()
                .putString("api_key", apiKeyInput.text.toString().trim())
                .putString("model", modelInput.text.toString().trim().ifEmpty { "gemini-2.5-flash" })
                .putString("voice_lang", if (langSpinner.selectedItemPosition == 1) "en-US" else "ar-SA")
                .apply()
            Toast.makeText(this, "تم حفظ الإعدادات", Toast.LENGTH_SHORT).show()
            updateStatus()
        }

        val micBtn = button("1. السماح بالميكروفون", "#0D9488") {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 101)
            } else {
                Toast.makeText(this, "إذن الميكروفون مفعّل بالفعل", Toast.LENGTH_SHORT).show()
            }
        }

        val accBtn = button("2. تفعيل خدمة KFG ماوس (إمكانية الوصول)", "#7C3AED") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        val note = TextView(this).apply {
            text = "\nملاحظة: بعد تفعيل الخدمة سيظهر شريط KFG ماوس عائماً.\nاضغط (تحدث) وقل مثلاً: افتح الإعدادات أو افتح يوتيوب وابحث عن..."
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
        }

        root.addView(title)
        root.addView(statusText)
        root.addView(apiLabel)
        root.addView(apiKeyInput)
        root.addView(modelLabel)
        root.addView(modelInput)
        root.addView(langLabel)
        root.addView(langSpinner)
        root.addView(saveBtn)
        root.addView(micBtn)
        root.addView(accBtn)
        root.addView(note)

        scroll.addView(root)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    private fun updateStatus() {
        val micOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val keyOk = !getSharedPreferences("kfg_prefs", Context.MODE_PRIVATE).getString("api_key", "").isNullOrBlank()
        val serviceOk = KfgAccessibilityService.isRunning
        statusText.text = "الميكروفون: ${if (micOk) "جاهز" else "غير مفعّل"} | API: ${if (keyOk) "محفوظ" else "مطلوب"} | الخدمة: ${if (serviceOk) "تعمل" else "متوقفة"}"
    }

    private fun label(text: String) = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(Color.parseColor("#CBD5E1"))
        setPadding(0, 20, 0, 8)
    }

    private fun button(text: String, colorHex: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.parseColor(colorHex))
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 20 }
        layoutParams = lp
        setOnClickListener { onClick() }
    }
}
