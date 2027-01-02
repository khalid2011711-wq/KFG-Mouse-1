package com.kfg.mouse

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Base64
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

class BubbleDrawable : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        val box = RectF(w * 0.03f, h * 0.03f, w * 0.97f, h * 0.97f)
        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#161618")
        canvas.drawRoundRect(box, w * 0.3f, h * 0.3f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.025f
        paint.color = Color.parseColor("#77777D")
        canvas.drawRoundRect(box, w * 0.3f, h * 0.3f, paint)

        paint.strokeWidth = w * 0.055f
        paint.color = Color.parseColor("#F2F2F4")
        canvas.drawRoundRect(RectF(w * 0.27f, h * 0.30f, w * 0.73f, h * 0.70f), w * 0.07f, h * 0.07f, paint)
        canvas.drawLine(w * 0.27f, h * 0.43f, w * 0.73f, h * 0.43f, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(w * 0.35f, h * 0.365f, w * 0.022f, paint)
        canvas.drawCircle(w * 0.43f, h * 0.365f, w * 0.022f, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

class KfgAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile
        var isRunning = false
    }

    private lateinit var wm: WindowManager
    private lateinit var bubble: TextView
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private lateinit var cursor: CursorView
    private lateinit var cursor2: CursorView
    private lateinit var status: TextView
    private val menu = mutableListOf<View>()
    private var panel: View? = null
    private val ui = Handler(Looper.getMainLooper())
    private val worker = Executors.newCachedThreadPool()
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var tVoiceEnd = 0L
    private var tCommand = 0L
    private var tFirstAction = 0L

    private fun timing(): String {
        if (tFirstAction == 0L) return ""
        val now = SystemClock.elapsedRealtime()
        val text = "⏱ استجابة %.1f ث | تنفيذ %.1f ث\n".format(
            (tFirstAction - tCommand) / 1000.0, (now - tFirstAction) / 1000.0)
        tFirstAction = 0L
        return text
    }
    private var lastCommand = ""
    private var lastCommandTime = 0L
    private var running = false
    private var runId = 0
    private var goal = ""
    private var asking = false
    private var steps = 0
    private var lastSignature = ""
    private var lastScreen = ""
    private var repeats = 0
    private var apps = ""
    private var nodes = listOf<AccessibilityNodeInfo>()
    private val history = mutableListOf<String>()
    private val sensitiveWords = listOf(
        "إرسال", "أرسل", "اتصال", "نشر", "مشاركة", "دفع", "تحويل", "شراء", "حذف", "إزالة",
        "send", "call", "post", "share", "pay", "transfer", "buy", "purchase", "delete", "remove"
    )

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    @Suppress("DEPRECATION")
    private fun screen(): Point {
        val p = Point()
        wm.defaultDisplay.getRealSize(p)
        return p
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        cursor = createCursor(false)
        cursor2 = createCursor(true)
        createStatus()
        createBubble()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        stopAgent("تمت المقاطعة")
    }

    override fun onDestroy() {
        isRunning = false
        running = false
        runId++
        CloudAgent.cancel()
        ui.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        closeMenu()
        closePanel()
        for (v in listOf(bubble, cursor, cursor2, status)) {
            try { wm.removeView(v) } catch (_: Exception) {}
        }
        super.onDestroy()
    }

    // ---------- الواجهة ----------
    private fun params(w: Int, h: Int, flags: Int): WindowManager.LayoutParams {
        val p = WindowManager.LayoutParams(
            w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.START
        return p
    }

    private val passive = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

    private val touchable = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

    private fun round(color: String, radius: Int): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(Color.parseColor(color))
        d.cornerRadius = dp(radius).toFloat()
        d.setStroke(dp(1), Color.parseColor("#55555A"))
        return d
    }

    private fun chip(label: String, color: String, size: Float): TextView {
        val t = TextView(this)
        t.text = label
        t.textSize = size
        t.gravity = Gravity.CENTER
        t.setTextColor(Color.WHITE)
        t.setPadding(dp(8), dp(6), dp(8), dp(6))
        t.background = round(color, 28)
        return t
    }

    private fun createBubble() {
        bubble = chip("", "#161618", 12f)
        bubble.background = BubbleDrawable()
        bubble.setPadding(0, 0, 0, 0)
        bubble.contentDescription = "KFG Mouse"
        bubbleParams = params(dp(48), dp(48), touchable)
        bubbleParams.x = dp(8)
        bubbleParams.y = dp(220)
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        bubble.setOnTouchListener { _, e ->
            val dx = e.rawX - touchX
            val dy = e.rawY - touchY
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = bubbleParams.x
                    startY = bubbleParams.y
                    touchX = e.rawX
                    touchY = e.rawY
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (moved || Math.abs(dx) > dp(8) || Math.abs(dy) > dp(8)) {
                        moved = true
                        closeMenu()
                        bubbleParams.x = startX + dx.toInt()
                        bubbleParams.y = startY + dy.toInt()
                        wm.updateViewLayout(bubble, bubbleParams)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        if (menu.isEmpty()) openMenu() else closeMenu()
                    }
                }
            }
            true
        }
        wm.addView(bubble, bubbleParams)
    }

    private fun openMenu() {
        val side = if (bubbleParams.x < screen().x / 2) 1 else -1
        val items = listOf<Pair<String, () -> Unit>>(
            "🎤" to { listen() },
            "⌨️" to { showKeyboard() },
            "⚙️" to { openSettings() },
            "⏹" to {
                cancelVoice()
                asking = false
                stopAgent("تم الإيقاف")
            }
        )
        val offsets = listOf(0 to -62, 54 to -30, 54 to 30, 0 to 62)
        items.forEachIndexed { i, item ->
            val b = chip(item.first, if (i == 3) "#B91C1C" else "#161618", 18f)
            val p = params(dp(48), dp(48), touchable)
            p.x = bubbleParams.x + dp(offsets[i].first) * side
            p.y = bubbleParams.y + dp(offsets[i].second)
            b.setOnClickListener {
                closeMenu()
                item.second()
            }
            wm.addView(b, p)
            menu.add(b)
        }
    }

    private fun closeMenu() {
        menu.forEach { try { wm.removeView(it) } catch (_: Exception) {} }
        menu.clear()
    }

    private fun closePanel() {
        panel?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        panel = null
    }

    private fun createStatus() {
        status = chip("", "#F2161618", 13f)
        status.maxLines = 6
        status.visibility = View.GONE
        val p = params(dp(300), WindowManager.LayoutParams.WRAP_CONTENT, passive)
        p.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        p.y = dp(36)
        wm.addView(status, p)
    }

    private fun say(msg: String) {
        status.text = msg
        status.visibility = if (msg.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun openSettings() {
        cancelVoice()
        stopAgent("")
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun showKeyboard() {
        closePanel()
        cancelVoice()
        if (running) stopAgent("اكتب أمرك")
        val row = LinearLayout(this)
        row.background = round("#F2161618", 24)
        row.setPadding(dp(8), dp(8), dp(8), dp(8))
        val input = EditText(this)
        input.hint = "اكتب الأمر..."
        input.setTextColor(Color.WHITE)
        input.setHintTextColor(Color.GRAY)
        val send = chip("تنفيذ", "#D97757", 14f)
        send.setOnClickListener {
            val text = input.text.toString().trim()
            closePanel()
            if (text.isNotEmpty()) ui.postDelayed({ start(text) }, 700)
        }
        val close = chip("✕", "#64748B", 14f)
        close.setOnClickListener { closePanel() }
        row.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(send)
        row.addView(close)
        val p = params(screen().x - dp(24), WindowManager.LayoutParams.WRAP_CONTENT, 0)
        p.x = dp(12)
        p.y = dp(90)
        wm.addView(row, p)
        panel = row
        input.requestFocus()
    }

    // ---------- الصوت ----------
    private fun cancelVoice() {
        listening = false
        recognizer?.destroy()
        recognizer = null
    }

    private fun listen() {
        if (listening) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            say("فعّل إذن الميكروفون من التطبيق أولاً")
            return
        }
        if (running) stopAgent("")
        cancelVoice()
        listening = true
        say("تحدث الآن...")
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { tVoiceEnd = SystemClock.elapsedRealtime() }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onError(error: Int) {
                if (!listening || recognizer !== r) return
                listening = false
                say("تعذر سماع الأمر (رمز $error)")
            }
            override fun onResults(results: Bundle?) {
                if (!listening || recognizer !== r) return
                listening = false
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (spoken.isNullOrBlank()) say("لم يصل نص صوتي") else start(spoken)
            }
        })
        val prefs = getSharedPreferences("kfg_prefs", Context.MODE_PRIVATE)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, prefs.getString("voice_lang", "ar-SA"))
        r.startListening(intent)
    }

    // ---------- تنفيذ المهمة ----------
    private fun start(text: String) {
        val prefs = getSharedPreferences("kfg_prefs", Context.MODE_PRIVATE)
        if (prefs.getString("api_key", "").isNullOrBlank()) {
            say("أدخل مفتاح API من الإعدادات")
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (text == lastCommand && now - lastCommandTime < 3000) return
        lastCommand = text
        lastCommandTime = now
        tCommand = if (tVoiceEnd > 0L) tVoiceEnd else now
        tVoiceEnd = 0L
        tFirstAction = 0L
        CloudAgent.cancel()
        ui.removeCallbacksAndMessages(null)
        passThrough(false)
        if (asking) {
            history.add("User answered: $text")
            goal = "$goal. $text"
        } else {
            history.clear()
            goal = text
        }
        asking = false
        running = true
        runId++
        steps = 0
        repeats = 0
        lastSignature = ""
        lastScreen = ""
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        apps = packageManager.queryIntentActivities(main, 0)
            .joinToString(", ") { it.loadLabel(packageManager).toString() }
        say("الهدف: $goal")
        later(500)
    }

    private fun stopAgent(msg: String) {
        runId++
        running = false
        CloudAgent.cancel()
        lastCommand = ""
        ui.removeCallbacksAndMessages(null)
        closePanel()
        cursor.hide()
        cursor2.hide()
        showOverlays(true)
        passThrough(false)
        say(timing() + msg)
        ui.postDelayed({ if (!listening) status.visibility = View.GONE }, 10000)
    }

    private fun later(delay: Long) {
        ui.postDelayed({ step() }, delay)
    }

    private fun showOverlays(show: Boolean) {
        val a = if (show) 1f else 0f
        bubble.alpha = a
        status.alpha = a
        cursor.alpha = a
        cursor2.alpha = a
    }

    private fun step() {
        if (!running) return
        if (steps >= 60) {
            stopAgent("توقف بعد 60 خطوة. أعطني أمراً لإكمال الباقي")
            return
        }
        steps++
        closeMenu()
        showOverlays(false)
        val myRun = runId
        ui.postDelayed({
            capture { image ->
                if (running && myRun == runId) {
                    showOverlays(true)
                    think(image, myRun)
                }
            }
        }, 150)
    }

    private fun capture(done: (String?) -> Unit) {
        val secret = allNodes().any { it.isPassword }
        if (Build.VERSION.SDK_INT < 30 || secret) {
            done(null)
            return
        }
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor,
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    val buffer = result.hardwareBuffer
                    val bitmap = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                        ?.copy(Bitmap.Config.ARGB_8888, false)
                    buffer.close()
                    if (bitmap == null) {
                        done(null)
                        return
                    }
                    val scale = 1024f / maxOf(bitmap.width, bitmap.height)
                    val small = Bitmap.createScaledBitmap(
                        bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true
                    )
                    val out = ByteArrayOutputStream()
                    small.compress(Bitmap.CompressFormat.JPEG, 65, out)
                    done(Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                }
                override fun onFailure(errorCode: Int) {
                    done(null)
                }
            })
    }

    private fun think(image: String?, myRun: Int) {
        val prefs = getSharedPreferences("kfg_prefs", Context.MODE_PRIVATE)
        val key = prefs.getString("api_key", "") ?: ""
        val model = prefs.getString("model", "gemini-flash-latest") ?: "gemini-flash-latest"
        val size = screen()
        nodes = allNodes()
            .filter { it.isVisibleToUser && (it.isClickable || it.isEditable || it.isScrollable || it.isCheckable || labelOf(it).isNotEmpty()) }
            .take(100)
        val list = nodes.mapIndexed { i, n ->
            val r = bounds(n)
            val type = if (n.isEditable) "input" else if (n.isClickable) "button"
                else if (n.isScrollable) "scroll" else "text"
            val state = if (n.isCheckable) (if (n.isChecked) " (on)" else " (off)") else ""
            "[$i] $type \"${labelOf(n).take(100)}\"$state @(${r.centerX() * 1000 / size.x},${r.centerY() * 1000 / size.y})"
        }.joinToString("\n")
        if (list == lastScreen && history.isNotEmpty()) {
            history.add("Note: element list did not change after the last step, check the screenshot")
        }
        lastScreen = list
        val currentGoal = goal
        val past = history.toList()
        val installed = apps
        val currentStep = steps
        ui.postDelayed({
            if (running && myRun == runId && steps == currentStep) say("⏳ أنتظر رد النموذج...")
        }, 8000)
        worker.execute {
            val s = CloudAgent.nextStep(key, model, currentGoal, list, installed, past, image)
            ui.post {
                if (running && myRun == runId) handle(s)
            }
        }
    }

    private fun handle(s: AgentStep) {
        val error = s.error
        if (error != null) {
            stopAgent(error)
            return
        }
        if (s.action == "done") {
            stopAgent("✅ " + s.text.ifBlank { "تم" })
            return
        }
        if (s.action == "ask_user") {
            stopAgent("❓ " + s.text + "\nأجبني بالمايك أو الكيبورد")
            asking = true
            return
        }
        val signature = "${s.action}:${s.id}:${s.x}:${s.y}:${s.text}"
        repeats = if (signature == lastSignature) repeats + 1 else 0
        lastSignature = signature
        val mayRepeat = s.action in listOf("swipe", "wait", "multi_tap", "hold_tap", "pinch")
        if (repeats >= 3 && !mayRepeat) {
            stopAgent("توقفت لأن الخطوة تتكرر دون نتيجة")
            return
        }
        say(s.thought.ifBlank { s.action })
        val node = nodes.getOrNull(s.id)
        val size = screen()
        var point: Point? = null
        if (node != null) {
            val r = bounds(node)
            point = Point(r.centerX(), r.centerY())
        } else if (s.x >= 0 && s.y >= 0) {
            point = Point(s.x * size.x / 1000, s.y * size.y / 1000)
        }
        val canCommit = s.action in listOf("tap", "long_press", "enter", "drag", "multi_tap", "hold_tap")
        var target = point?.let { textAt(it.x, it.y) } ?: ""
        val second = second(s)
        if (second != null) target += " " + textAt(second.x, second.y)
        target = target.lowercase()
        if (canCommit && (s.sensitive || sensitiveWords.any { target.contains(it) })) {
            confirm(s, node, point)
        } else {
            perform(s, node, point)
        }
    }

    private fun second(s: AgentStep): Point? {
        if (s.x2 < 0 || s.y2 < 0) return null
        val size = screen()
        return Point(s.x2 * size.x / 1000, s.y2 * size.y / 1000)
    }

    private fun confirm(s: AgentStep, node: AccessibilityNodeInfo?, point: Point?) {
        closePanel()
        if (point != null) cursor.moveTo(point)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.background = round("#F2161618", 24)
        box.setPadding(dp(12), dp(12), dp(12), dp(12))
        val typed = history.lastOrNull { it.startsWith("type") }?.substringBefore(" | ") ?: ""
        val title = TextView(this)
        title.text = "تأكيد: ${s.thought}\n$typed"
        title.setTextColor(Color.WHITE)
        box.addView(title)
        val yes = chip("تأكيد", "#16A34A", 16f)
        yes.setOnClickListener {
            closePanel()
            ui.postDelayed({ if (running) perform(s, node, point) }, 300)
        }
        val no = chip("إلغاء", "#DC2626", 16f)
        no.setOnClickListener { stopAgent("تم إلغاء الإجراء") }
        box.addView(yes)
        box.addView(no)
        val p = params(dp(300), WindowManager.LayoutParams.WRAP_CONTENT, touchable)
        p.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        p.y = dp(60)
        wm.addView(box, p)
        panel = box
    }

    private fun perform(s: AgentStep, node: AccessibilityNodeInfo?, point: Point?) {
        var result = "ok"
        if (tFirstAction == 0L) tFirstAction = SystemClock.elapsedRealtime()
        var wait = 1500L
        val size = screen()
        val other = second(s)
        if (s.action != "multi_tap" && s.action != "hold_tap" && s.action != "pinch") cursor2.hide()
        when (s.action) {
            "tap", "long_press" -> {
                if (point == null) result = "no target" else {
                    val long = s.action == "long_press"
                    val time = if (long) 800L else 70L
                    cursor.moveTo(point)
                    ui.postDelayed({
                        cursor.ripple()
                        gesture(stroke(point, point, 0L, time))
                    }, 260)
                    wait = if (long) 2200L else 1700L
                }
            }
            "multi_tap", "hold_tap" -> {
                if (point == null || other == null) result = "need two points" else {
                    val hold = s.action == "hold_tap"
                    cursor.moveTo(point)
                    cursor2.moveTo(other)
                    ui.postDelayed({
                        cursor.ripple()
                        cursor2.ripple()
                        gesture(
                            stroke(point, point, 0L, if (hold) 1200L else 80L),
                            stroke(other, other, if (hold) 300L else 0L, 80L)
                        )
                    }, 260)
                    wait = 2200L
                }
            }
            "pinch" -> {
                val c = point ?: Point(size.x / 2, size.y / 2)
                val near = size.x / 12
                val far = size.x / 3
                val from = if (s.text.trim() == "in") far else near
                val to = if (s.text.trim() == "in") near else far
                val a = Point(c.x - from, c.y)
                val b = Point(c.x + from, c.y)
                val a2 = Point(c.x - to, c.y)
                val b2 = Point(c.x + to, c.y)
                cursor.moveTo(a)
                cursor2.moveTo(b)
                ui.postDelayed({
                    cursor.moveTo(a2, 500L)
                    cursor2.moveTo(b2, 500L)
                    gesture(stroke(a, a2, 0L, 500L), stroke(b, b2, 0L, 500L))
                }, 260)
                wait = 2000L
            }
            "drag" -> {
                if (point == null || other == null) result = "no target" else {
                    cursor.moveTo(point)
                    ui.postDelayed({
                        cursor.moveTo(other, 700L)
                        gesture(stroke(point, other, 0L, 700L))
                    }, 260)
                    wait = 2200L
                }
            }
            "swipe" -> {
                val cx = size.x / 2
                val cy = size.y / 2
                val ax = size.x * 3 / 10
                val ay = size.y / 4
                val path = when (s.direction) {
                    "down" -> Point(cx, cy - ay) to Point(cx, cy + ay)
                    "left" -> Point(cx + ax, cy) to Point(cx - ax, cy)
                    "right" -> Point(cx - ax, cy) to Point(cx + ax, cy)
                    else -> Point(cx, cy + ay) to Point(cx, cy - ay)
                }
                gesture(stroke(path.first, path.second, 0L, 350L))
            }
            "type" -> result = typeText(s.text, node, point)
            "enter" -> {
                val field = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: node
                val sent = Build.VERSION.SDK_INT >= 30 && field != null &&
                    field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                if (!sent) result = "enter failed, tap the button instead"
            }
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            "open_app" -> {
                if (!openApp(s.text)) result = "app not found"
                wait = 2800L
            }
            "wait" -> wait = 2500L
            else -> result = "unknown action"
        }
        history.add("${s.action} ${s.text} at(${s.x},${s.y}) id=${s.id} | $result | ${s.note}")
        later(wait)
    }

    private fun typeText(text: String, node: AccessibilityNodeInfo?, point: Point?): String {
        val field = if (node != null && node.isEditable) node else nodes.firstOrNull {
            it.isEditable && (point == null || bounds(it).contains(point.x, point.y))
        }
        if (field == null) return "no input field, tap it first"
        if (field.isPassword) return "refused: password field"
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val ok = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return if (ok) "ok" else "typing failed"
    }

    private fun openApp(name: String): Boolean {
        val query = name.trim().lowercase()
        if (query.isEmpty()) return false
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val all = packageManager.queryIntentActivities(main, 0)
        val match = all.firstOrNull { it.loadLabel(packageManager).toString().lowercase() == query }
            ?: all.firstOrNull { it.loadLabel(packageManager).toString().lowercase().contains(query) }
            ?: return false
        val launch = packageManager.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return false
        startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    // ---------- قراءة الشاشة واللمس ----------
    private fun allNodes(): List<AccessibilityNodeInfo> {
        val list = mutableListOf<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null) return
            list.add(n)
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(rootInActiveWindow)
        return list
    }

    private fun bounds(n: AccessibilityNodeInfo): Rect {
        val r = Rect()
        n.getBoundsInScreen(r)
        return r
    }

    private fun labelOf(n: AccessibilityNodeInfo): String {
        if (n.isPassword) return "password field"
        return (n.text ?: n.contentDescription ?: "").toString().replace("\n", " ").trim()
    }

    private fun textAt(x: Int, y: Int): String =
        allNodes().filter { bounds(it).contains(x, y) }.joinToString(" ") { labelOf(it) }

    private fun passThrough(on: Boolean) {
        bubbleParams.flags = if (on) touchable or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else touchable
        wm.updateViewLayout(bubble, bubbleParams)
    }

    private fun stroke(from: Point, to: Point, delay: Long, duration: Long): GestureDescription.StrokeDescription {
        val path = Path()
        path.moveTo(maxOf(from.x, 0).toFloat(), maxOf(from.y, 0).toFloat())
        if (from != to) path.lineTo(maxOf(to.x, 0).toFloat(), maxOf(to.y, 0).toFloat())
        return GestureDescription.StrokeDescription(path, delay, duration)
    }

    private fun gesture(vararg strokes: GestureDescription.StrokeDescription) {
        passThrough(true)
        val builder = GestureDescription.Builder()
        strokes.forEach { builder.addStroke(it) }
        ui.postDelayed({ dispatchGesture(builder.build(), null, null) }, 60)
        val end = strokes.maxOf { it.startTime + it.duration }
        ui.postDelayed({ passThrough(false) }, end + 300)
    }

    // ---------- الماوس ----------
    private fun createCursor(isSecond: Boolean): CursorView {
        val view = CursorView(isSecond)
        view.visibility = View.GONE
        view.layout = params(dp(56), dp(56), passive)
        wm.addView(view, view.layout)
        return view
    }

    private inner class CursorView(private val isSecond: Boolean) : View(this@KfgAccessibilityService) {
        lateinit var layout: WindowManager.LayoutParams
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var wave = 1f
        private var mover: ValueAnimator? = null

        fun hide() {
            mover?.cancel()
            visibility = GONE
        }

        fun moveTo(target: Point, time: Long = 230L) {
            val half = dp(28)
            if (visibility != VISIBLE) {
                layout.x = screen().x / 2 - half
                layout.y = screen().y / 2 - half
                visibility = VISIBLE
            }
            val fromX = layout.x
            val fromY = layout.y
            mover?.cancel()
            val a = ValueAnimator.ofFloat(0f, 1f)
            a.duration = time
            a.addUpdateListener {
                val t = it.animatedValue as Float
                layout.x = fromX + ((target.x - half - fromX) * t).toInt()
                layout.y = fromY + ((target.y - half - fromY) * t).toInt()
                wm.updateViewLayout(this, layout)
            }
            mover = a
            a.start()
        }

        fun ripple() {
            val a = ValueAnimator.ofFloat(0f, 1f)
            a.duration = 300
            a.addUpdateListener {
                wave = it.animatedValue as Float
                invalidate()
            }
            a.start()
        }

        override fun onDraw(canvas: Canvas) {
            val c = width / 2f
            val u = resources.displayMetrics.density
            if (wave < 1f) {
                val alpha = (180 * (1 - wave)).toInt()
                paint.clearShadowLayer()
                paint.pathEffect = null
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 3 * u
                paint.color = Color.argb(alpha, 255, 255, 255)
                canvas.drawCircle(c, c, wave * 18 * u, paint)
                paint.strokeWidth = 1.5f * u
                paint.color = Color.argb(alpha, 28, 28, 30)
                canvas.drawCircle(c, c, wave * 18 * u, paint)
            }
            val p = Path()
            p.moveTo(c, c)
            p.lineTo(c, c + 19 * u)
            p.lineTo(c + 5 * u, c + 14.5f * u)
            p.lineTo(c + 13.5f * u, c + 14 * u)
            p.close()
            paint.pathEffect = CornerPathEffect(2 * u)
            paint.style = Paint.Style.STROKE
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = 2.5f * u
            paint.color = Color.WHITE
            paint.setShadowLayer(3 * u, 0f, 1.5f * u, Color.argb(100, 0, 0, 0))
            canvas.drawPath(p, paint)
            paint.clearShadowLayer()
            paint.style = Paint.Style.FILL
            paint.color = Color.parseColor("#1C1C1E")
            canvas.drawPath(p, paint)
            paint.pathEffect = null
            if (isSecond) {
                paint.color = Color.WHITE
                canvas.drawCircle(c + 4 * u, c + 9.5f * u, 1.8f * u, paint)
            }
        }
    }
}
// END
