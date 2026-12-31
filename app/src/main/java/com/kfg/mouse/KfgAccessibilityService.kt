package com.kfg.mouse

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

class KfgAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var isRunning = false
    }

    private lateinit var wm: WindowManager
    private lateinit var barView: LinearLayout
    private lateinit var barParams: WindowManager.LayoutParams
    private lateinit var cursorView: View
    private lateinit var cursorParams: WindowManager.LayoutParams
    private lateinit var statusTv: TextView
    private lateinit var confirmRow: LinearLayout

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private var speechRecognizer: SpeechRecognizer? = null

    private var agentActive = false
    private var pendingDecision: AgentDecision? = null
    private var pendingGoal = ""
    private val history = mutableListOf<String>()
    private var stepCount = 0
    private var runId = 0

    private val sensitiveWords = listOf(
        "دفع", "تحويل", "شراء", "حذف", "إزالة", "كلمة المرور",
        "pay", "transfer", "buy", "purchase", "delete", "remove", "password"
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createCursor()
        createBar()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        stopAgent("تمت المقاطعة")
    }

    override fun onDestroy() {
        isRunning = false
        agentActive = false
        mainHandler.removeCallbacksAndMessages(null)
        speechRecognizer?.destroy()
        try { wm.removeView(barView) } catch (_: Exception) {}
        try { wm.removeView(cursorView) } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun createCursor() {
        cursorView = object : View(this) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

            override fun onDraw(canvas: Canvas) {
                val p = Path()
                p.moveTo(4f, 4f)
                p.lineTo(4f, 52f)
                p.lineTo(18f, 38f)
                p.lineTo(30f, 58f)
                p.lineTo(38f, 54f)
                p.lineTo(26f, 34f)
                p.lineTo(44f, 34f)
                p.close()
                paint.style = Paint.Style.FILL
                paint.color = Color.parseColor("#38BDF8")
                canvas.drawPath(p, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 4f
                paint.color = Color.BLACK
                canvas.drawPath(p, paint)
            }
        }
        cursorView.visibility = View.GONE

        cursorParams = WindowManager.LayoutParams(
            70, 70,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        cursorParams.gravity = Gravity.TOP or Gravity.START
        wm.addView(cursorView, cursorParams)
    }

    private fun makeButton(label: String, color: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.setTextColor(Color.WHITE)
        b.setBackgroundColor(Color.parseColor(color))
        b.setOnClickListener { onClick() }
        return b
    }

    private fun createBar() {
        val bg = GradientDrawable()
        bg.setColor(Color.parseColor("#E60F172A"))
        bg.cornerRadius = 28f

        barView = LinearLayout(this)
        barView.orientation = LinearLayout.VERTICAL
        barView.background = bg
        barView.setPadding(20, 14, 20, 14)

        val topRow = LinearLayout(this)

        val dragHandle = TextView(this)
        dragHandle.text = "⋮⋮ KFG"
        dragHandle.setTextColor(Color.parseColor("#38BDF8"))
        dragHandle.setPadding(8, 8, 16, 8)

        topRow.addView(dragHandle)
        topRow.addView(makeButton("تحدث", "#0284C7") { startListening() })
        topRow.addView(makeButton("إيقاف", "#DC2626") {
            speechRecognizer?.cancel()
            stopAgent("تم الإيقاف")
        })

        statusTv = TextView(this)
        statusTv.text = "جاهز للأوامر الصوتية"
        statusTv.setTextColor(Color.WHITE)
        statusTv.maxLines = 2

        confirmRow = LinearLayout(this)
        confirmRow.visibility = View.GONE
        confirmRow.addView(makeButton("تأكيد", "#16A34A") {
            val d = pendingDecision
            pendingDecision = null
            confirmRow.visibility = View.GONE
            if (d != null && agentActive) execute(d, true)
        })
        confirmRow.addView(makeButton("إلغاء", "#64748B") {
            stopAgent("تم إلغاء الإجراء")
        })

        barView.addView(topRow)
        barView.addView(statusTv)
        barView.addView(confirmRow)

        barParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        barParams.gravity = Gravity.TOP or Gravity.START
        barParams.x = 40
        barParams.y = 140

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        dragHandle.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) {
                startX = barParams.x
                startY = barParams.y
                touchX = e.rawX
                touchY = e.rawY
            } else if (e.action == MotionEvent.ACTION_MOVE) {
                barParams.x = startX + (e.rawX - touchX).toInt()
                barParams.y = startY + (e.rawY - touchY).toInt()
                wm.updateViewLayout(barView, barParams)
            }
            true
        }

        wm.addView(barView, barParams)
    }

    private fun startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            statusTv.text = "فعّل إذن الميكروفون من التطبيق أولاً"
            return
        }
        val prefs = getSharedPreferences("kfg_prefs", Context.MODE_PRIVATE)
        if (prefs.getString("api_key", "").isNullOrBlank()) {
            statusTv.text = "أدخل مفتاح API داخل التطبيق أولاً"
            return
        }

        stopAgent("تحدث الآن...")
        speechRecognizer?.destroy()
        val recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        speechRecognizer = recognizer

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onError(error: Int) {
                statusTv.text = "تعذر سماع الأمر (رمز $error)"
            }

            override fun onResults(results: Bundle?) {
                val spoken = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                if (spoken.isNullOrBlank()) {
                    statusTv.text = "لم يصل نص صوتي"
                } else {
                    beginGoal(spoken)
                }
            }
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, prefs.getString("voice_lang", "ar-SA"))
        recognizer.startListening(intent)
    }

    private fun beginGoal(goal: String) {
        agentActive = true
        pendingGoal = goal
        history.clear()
        stepCount = 0
        statusTv.text = "الهدف: $goal"
        nextStep()
    }

    private fun stopAgent(msg: String) {
        runId++
        agentActive = false
        pendingDecision = null
        mainHandler.removeCallbacksAndMessages(null)
        confirmRow.visibility = View.GONE
        cursorView.visibility = View.GONE
        statusTv.text = msg
    }

    private fun nextStep() {
        if (!agentActive) return
        if (stepCount >= 12) {
            stopAgent("توقف بعد 12 خطوة للأمان")
            return
        }
        stepCount++

        val prefs = getSharedPreferences("kfg_prefs", Context.MODE_PRIVATE)
        val apiKey = prefs.getString("api_key", "") ?: ""
        val model = prefs.getString("model", "gemini-2.5-flash") ?: "gemini-2.5-flash"
        val metrics = resources.displayMetrics
        val elements = screenElements()
        val goal = pendingGoal
        val past = history.toList()
        val myRun = runId

        executor.execute {
            val decision = CloudAgent.nextAction(
                apiKey, model, goal, elements, past,
                metrics.widthPixels, metrics.heightPixels
            )
            mainHandler.post {
                if (agentActive && myRun == runId) {
                    val error = decision.error
                    if (error != null) stopAgent(error) else execute(decision, false)
                }
            }
        }
    }

    private fun execute(d: AgentDecision, confirmed: Boolean) {
        if (!confirmed && (d.action == "click" || d.action == "type")) {
            val target = (textAt(d.x, d.y) + " " + d.thought).lowercase()
            if (sensitiveWords.any { target.contains(it) }) {
                pendingDecision = d
                moveCursor(d.x, d.y)
                statusTv.text = "تأكيد إجراء حساس: ${d.thought}"
                confirmRow.visibility = View.VISIBLE
                return
            }
        }

        statusTv.text = d.thought.ifBlank { d.action }
        history.add("${d.action}(${d.x},${d.y},${d.text})")

        when (d.action) {
            "click" -> {
                moveCursor(d.x, d.y)
                mainHandler.postDelayed({
                    tap(d.x, d.y)
                    later(900)
                }, 220)
            }
            "type" -> {
                moveCursor(d.x, d.y)
                typeText(d.x, d.y, d.text)
                later(900)
            }
            "scroll" -> {
                scroll(d.direction)
                later(900)
            }
            "back" -> {
                performGlobalAction(GLOBAL_ACTION_BACK)
                later(800)
            }
            "home" -> {
                performGlobalAction(GLOBAL_ACTION_HOME)
                later(800)
            }
            "open_app" -> {
                if (!openApp(d.text)) history.add("failed_open:${d.text}")
                later(1400)
            }
            "wait" -> later(1500)
            "done" -> stopAgent(d.text.ifBlank { "تم التنفيذ" })
            else -> stopAgent("أمر غير معروف")
        }
    }

    private fun later(delayMs: Long) {
        mainHandler.postDelayed({ nextStep() }, delayMs)
    }

    private fun moveCursor(x: Int, y: Int) {
        cursorParams.x = x
        cursorParams.y = y
        cursorView.visibility = View.VISIBLE
        wm.updateViewLayout(cursorView, cursorParams)
    }

    private fun gesture(path: Path, duration: Long) {
        val stroke = GestureDescription.StrokeDescription(path, 0L, duration)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun tap(x: Int, y: Int) {
        if (x < 0 || y < 0) return
        val path = Path()
        path.moveTo(x.toFloat(), y.toFloat())
        gesture(path, 60L)
    }

    private fun scroll(direction: String) {
        val w = resources.displayMetrics.widthPixels.toFloat()
        val h = resources.displayMetrics.heightPixels.toFloat()
        val from = if (direction == "up") h * 0.30f else h * 0.75f
        val to = if (direction == "up") h * 0.75f else h * 0.30f
        val path = Path()
        path.moveTo(w / 2f, from)
        path.lineTo(w / 2f, to)
        gesture(path, 300L)
    }

    private fun allNodes(): List<AccessibilityNodeInfo> {
        val list = mutableListOf<AccessibilityNodeInfo>()
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null) return
            list.add(node)
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(rootInActiveWindow)
        return list
    }

    private fun bounds(node: AccessibilityNodeInfo): Rect {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        return rect
    }

    private fun labelOf(node: AccessibilityNodeInfo): String {
        if (node.isPassword) return "password"
        return (node.text ?: node.contentDescription ?: "").toString().replace("\n", " ").trim()
    }

    private fun screenElements(): String {
        return allNodes()
            .filter { it.isClickable || it.isEditable || labelOf(it).isNotEmpty() }
            .take(60)
            .joinToString("\n") {
                val r = bounds(it)
                val type = if (it.isEditable) "input" else if (it.isClickable) "btn" else "txt"
                "[$type] \"${labelOf(it)}\" @(${r.centerX()},${r.centerY()})"
            }
    }

    private fun textAt(x: Int, y: Int): String {
        return allNodes()
            .filter { bounds(it).contains(x, y) }
            .joinToString(" ") { labelOf(it) }
    }

    private fun typeText(x: Int, y: Int, text: String) {
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        val field = allNodes().firstOrNull { it.isEditable && bounds(it).contains(x, y) }
        if (field != null) {
            field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } else {
            tap(x, y)
            mainHandler.postDelayed({
                rootInActiveWindow
                    ?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    ?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }, 350)
        }
    }

    private fun openApp(name: String): Boolean {
        val query = name.trim().lowercase()
        if (query.isEmpty()) return false
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val match = packageManager.queryIntentActivities(main, 0).firstOrNull {
            it.loadLabel(packageManager).toString().lowercase().contains(query)
        } ?: return false
        val launch = packageManager.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launch)
        return true
    }
}
// END
