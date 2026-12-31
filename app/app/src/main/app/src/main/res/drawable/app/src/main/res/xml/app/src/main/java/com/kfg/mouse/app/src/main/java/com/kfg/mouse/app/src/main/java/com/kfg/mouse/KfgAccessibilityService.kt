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
    private lateinit var micBtn: Button
    private lateinit var stopBtn: Button
    private lateinit var confirmRow: LinearLayout

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private var speechRecognizer: SpeechRecognizer? = null

    @Volatile
    private var agentActive = false
    @Volatile
    private var waitingConfirmation = false
    private var pendingDecision: AgentDecision? = null
    private var pendingGoal: String = ""
    private val history = mutableListOf<String>()
    private var stepCount = 0

    private val sensitiveWords = listOf(
        "دفع", "تحويل", "شراء", "حذف", "إزالة", "كلمة المرور",
        "pay", "transfer", "buy", "purchase", "delete", "remove", "password"
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createCursorOverlay()
        createFloatingBar()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        stopAgent("تمت المقاطعة")
    }

    override fun onDestroy() {
        isRunning = false
        agentActive = false
        speechRecognizer?.destroy()
        try { wm.removeView(barView) } catch (_: Exception) {}
        try { wm.removeView(cursorView) } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun createCursorOverlay() {
        cursorView = object : View(this) {
            private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#38BDF8")
                style = Paint.Style.FILL
            }
            private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                style = Paint.Style.STROKE
                strokeWidth = 4f
            }
            override fun onDraw(canvas: Canvas) {
                val p = Path().apply {
                    moveTo(4f, 4f)
                    lineTo(4f, 52f)
                    lineTo(18f, 38f)
                    lineTo(30f, 58f)
                    lineTo(38f, 54f)
                    lineTo(26f, 34f)
                    lineTo(44f, 34f)
                    close()
                }
                canvas.drawPath(p, fill)
                canvas.drawPath(p, stroke)
            }
        }.apply { visibility = View.GONE }

        cursorParams = WindowManager.LayoutParams(
            70, 70,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 200
            y = 400
        }
        wm.addView(cursorView, cursorParams)
    }

    private fun createFloatingBar() {
        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#E60F172A"))
            cornerRadius = 28f
            setStroke(2, Color.parseColor("#38BDF8"))
        }

        barView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg
            setPadding(20, 14, 20, 14)
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dragHandle = TextView(this).apply {
            text = "⋮⋮ KFG"
            textSize = 13f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(8, 8, 16, 8)
        }

        micBtn = Button(this).apply {
            text = "تحدث"
            textSize = 13f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#0284C7"))
            setOnClickListener { startVoiceListening() }
        }

        stopBtn = Button(this).apply {
            text = "إيقاف"
            textSize = 13f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#DC2626"))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = 12 }
            layoutParams = lp
            setOnClickListener { stopAgent("تم الإيقاف") }
        }

        statusTv = TextView(this).apply {
            text = "جاهز للأوامر الصوتية"
            textSize = 12f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(4, 8, 4, 2)
            maxLines = 2
        }

        confirmRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            setPadding(0, 8, 0, 0)
        }

        val approveBtn = Button(this).apply {
            text = "تأكيد"
            setBackgroundColor(Color.parseColor("#16A34A"))
            setTextColor(Color.WHITE)
            setOnClickListener {
                val d = pendingDecision
                confirmRow.visibility = View.GONE
                waitingConfirmation = false
                if (d != null && agentActive) {
                    executeDecision(d, skipSafety = true)
                }
            }
        }
        val cancelBtn = Button(this).apply {
            text = "إلغاء"
            setBackgroundColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            setOnClickListener {
                confirmRow.visibility = View.GONE
                waitingConfirmation = false
                stopAgent("تم إلغاء الإجراء الحساس")
            }
        }
        confirmRow.addView(approveBtn)
        confirmRow.addView(cancelBtn)

        topRow.addView(dragHandle)
        topRow.addView(micBtn)
        topRow.addView(stopBtn)
        barView.addView(topRow)
        barView.addView(statusTv)
        barView.addView(confirmRow)

        barParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 140
        }

        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        dragHandle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = barParams.x
                    initY = barParams.y
                    touchX = e.rawX
                    touchY = e.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    barParams.x = initX + (e.rawX - touchX).toInt()
                    barParams.y = initY + (e.rawY - touchY).toInt()
                    wm.updateViewLayout(barView, barParams)
                    true
                }
                else -> false
            }
        }

        wm.addView(barView, barParams)
    }

    private fun startVoiceListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            statusTv.text = "فعّل إذن الميكروفون من التطبيق أولاً"
            return
        }
        val prefs = getSharedPreferences("kfg_prefs", Context.MODE_PRIVATE)
        val apiKey = prefs.getString("api_key", "") ?: ""
        if (apiKey.isBlank()) {
            statusTv.text = "أدخل مفتاح Gemini API داخل التطبيق أولاً"
            return
        }

        stopAgent("أستمع إليك الآن...")
        val lang = prefs.getString("voice_lang", "ar-SA") ?: "ar-SA"

        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    statusTv.text = "تحدث الآن..."
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    statusTv.text = "جارٍ فهم الأمر..."
                }
                override fun onError(error: Int) {
                    statusTv.text = "لم أسمع بوضوح، حاول مرة أخرى"
                }
                override fun onResults(results: Bundle?) {
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (spoken.isNullOrBlank()) {
                        statusTv.text = "لم يصل نص صوتي"
                    } else {
                        beginGoal(spoken)
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        speechRecognizer?.startListening(intent)
    }

    private fun beginGoal(goal: String) {
        agentActive = true
        waitingConfirmation = false
        confirmRow.visibility = View.GONE
        pendingGoal = goal
        history.clear()
        stepCount = 0
        cursorView.visibility = View.VISIBLE
        statusTv.text = "الهدف: $goal"
        runNextStep()
    }

    private fun stopAgent(msg: String) {
        agentActive = false
        waitingConfirmation = false
        pendingDecision = null
        mainHandler.post {
            confirmRow.visibility = View.GONE
            cursorView.visibility = View.GONE
            statusTv.text = msg
        }
    }

    private fun runNextStep() {
        if (!agentActive || waitingConfirmation) return
        if (stepCount >= 12) {
            stopAgent("توقف بعد 12 خطوة للأمان")
            return
        }
        stepCount++

        val prefs = getSharedPreferences("kfg_prefs", Context.MODE_PRIVATE)
        val apiKey = prefs.getString("api_key", "") ?: ""
        val model = prefs.getString("model", "gemini-2.5-flash") ?: "gemini-2.5-flash"

        val metrics = resources.displayMetrics
        val elements = collectScreenElements()

        executor.execute {
            val decision = CloudAgent.nextAction(
                apiKey = apiKey,
                model = model,
                userGoal = pendingGoal,
                screenElements = elements,
                history = history,
                screenWidth = metrics.widthPixels,
                screenHeight = metrics.heightPixels
            )
            mainHandler.post {
                if (!agentActive) return@post
                if (decision.error != null) {
                    stopAgent(decision.error)
                    return@post
                }
                executeDecision(decision, skipSafety = false)
            }
        }
    }

    private fun executeDecision(d: AgentDecision, skipSafety: Boolean) {
        if (!skipSafety && (d.action == "click" || d.action == "type")) {
            val labelAtPoint = findTextNear(d.x, d.y).lowercase()
            val thoughtLower = d.thought.lowercase()
            if (sensitiveWords.any { labelAtPoint.contains(it) || thoughtLower.contains(it) }) {
                waitingConfirmation = true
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
                    performTap(d.x, d.y)
                    scheduleNext(900)
                }, 220)
            }
            "type" -> {
                moveCursor(d.x, d.y)
                performType(d.x, d.y, d.text)
                scheduleNext(900)
            }
            "scroll" -> {
                performScroll(d.direction)
                scheduleNext(900)
            }
            "back" -> {
                performGlobalAction(GLOBAL_ACTION_BACK)
                scheduleNext(800)
            }
            "home" -> {
                performGlobalAction(GLOBAL_ACTION_HOME)
                scheduleNext(800)
            }
            "open_app" -> {
                val opened = openAppByName(d.text)
                if (!opened) history.add("failed_open:${d.text}")
                scheduleNext(1400)
            }
            "wait" -> scheduleNext(1500)
            "done" -> stopAgent(d.text.ifBlank { "تم التنفيذ" })
            else -> stopAgent("اكتملت المهمة")
        }
    }

    private fun scheduleNext(delayMs: Long) {
        mainHandler.postDelayed({ runNextStep() }, delayMs)
    }

    private fun moveCursor(x: Int, y: Int) {
        cursorParams.x = (x - 10).coerceAtLeast(0)
        cursorParams.y = (y - 10).coerceAtLeast(0)
        cursorView.visibility = View.VISIBLE
        wm.updateViewLayout(cursorView, cursorParams)
    }

    private fun performTap(x: Int, y: Int) {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun performScroll(direction: String) {
        val w = resources.displayMetrics.widthPixels.toFloat()
        val h = resources.displayMetrics.heightPixels.toFloat()
        val startY = if (direction == "up") h * 0.30f else h * 0.75f
        val endY = if (direction == "up") h * 0.75f else h * 0.30f
        val path = Path().apply {
            moveTo(w / 2f, startY)
            lineTo(w / 2f, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 300L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun performType(x: Int, y: Int, text: String) {
        val editable = findEditableAt(rootInActiveWindow, x, y)
        if (editable != null) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } else {
            performTap(x, y)
            mainHandler.postDelayed({
                val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                }
                focused?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }, 350)
        }
    }

    private fun openAppByName(query: String): Boolean {
        val q = query.trim().lowercase()
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(intent, 0)
        val match = apps.firstOrNull {
            val label = it.loadLabel(packageManager).toString().lowercase()
            label.contains(q) || q.contains(label)
        } ?: return false
        val launch = packageManager.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launch)
        return true
    }

    private fun collectScreenElements(): String {
        val root = rootInActiveWindow ?: return "No active screen"
        val sb = StringBuilder()
        var count = 0
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || count >= 60) return
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val label = (node.text ?: node.contentDescription ?: "").toString().replace("\n", " ").trim()
            if ((node.isClickable || node.isEditable || label.isNotEmpty()) && rect.width() > 0 && rect.height() > 0) {
                val type = when {
                    node.isEditable -> "input"
                    node.isClickable -> "btn"
                    else -> "txt"
                }
                sb.append("[$type] \"$label\" @(${rect.centerX()},${rect.centerY()})\n")
                count++
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i))
            }
        }
        walk(root)
        return sb.toString()
    }

    private fun findEditableAt(node: AccessibilityNodeInfo?, x: Int, y: Int): AccessibilityNodeInfo? {
        if (node == null) return null
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (node.isEditable && rect.contains(x, y)) return node
        for (i in 0 until node.childCount) {
            val found = findEditableAt(node.getChild(i), x, y)
            if (found != null) return found
        }
        return null
    }

    private fun findTextNear(x: Int, y: Int): String {
        val root = rootInActiveWindow ?: return ""
        var result = ""
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || result.isNotEmpty()) return
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val t = (node.text ?: node.contentDescription ?: "").toString()
            if (t.isNotBlank() && rect.contains(x, y)) {
                result = t
                return
            }
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(root)
        return result
    }
}
