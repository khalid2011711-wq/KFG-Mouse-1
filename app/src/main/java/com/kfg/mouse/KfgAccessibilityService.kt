package com.kfg.mouse

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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

class KfgAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var isRunning = false
    }

    private lateinit var wm: WindowManager
    private lateinit var bubble: TextView
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private lateinit var cursor: CursorView
    private lateinit var cursorParams: WindowManager.LayoutParams
    private lateinit var status: TextView

    private val menu = mutableListOf<View>()
    private var panel: View? = null
    private val ui = Handler(Looper.getMainLooper())
    private val worker = Executors.newCachedThreadPool()
    private var recognizer: SpeechRecognizer? = null
    private var animator: ValueAnimator? = null

    private var running = false
    private var runId = 0
    private var goal = ""
    private var asking = false
    private var steps = 0
    private var lastSignature = ""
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
        createCursor()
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
        ui.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        closeMenu()
        closePanel()
        for (v in listOf(bubble, cursor, status)) {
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
        d.setStroke(dp(1), Color.parseColor("#38BDF8"))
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
        bubble = chip("KFG", "#E60F172A", 14f)
        bubbleParams = params(dp(56), dp(56), touchable)
        bubbleParams.x = dp(8)
        bubbleParams.y = dp(220)

        var startX = 0
        var startY = 0
        var 
