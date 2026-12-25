package com.jarvis.android

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Optional user-enabled floating overlay inspired by Freefall / Skydive:
 * 1) Draggable glowing pill over other apps with quick controls.
 * 2) Click-through target highlight reticle drawn before/during screen actions.
 * 3) Interactive fail-closed confirmation card when SafetyGate flags a risky action.
 */
class JarvisOverlayService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager

    private var pillView: LinearLayout? = null
    private var pillParams: WindowManager.LayoutParams? = null
    private var pillDot: View? = null
    private var pillLabel: TextView? = null
    private var expandedPanel: LinearLayout? = null
    private var expanded = false

    private var confirmCard: LinearLayout? = null
    private var reticleView: ReticleOverlayView? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        JarvisRuntime.setOverlayRunning(true)
        attachPill()
        observeRuntime()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    @SuppressLint("ClickableViewAccessibility")
    private fun attachPill() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }

        val pillBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(24).toFloat()
            setColor(Color.parseColor("#E6061221"))
            setStroke(dp(1), Color.parseColor("#32E6FF"))
        }

        val dot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply {
                marginEnd = dp(8)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#32E6FF"))
            }
        }
        pillDot = dot

        val label = TextView(this).apply {
            text = "JARVIS"
            setTextColor(Color.parseColor("#E8FAFF"))
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        pillLabel = label

        val pillRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg
            setPadding(dp(14), dp(10), dp(14), dp(10))
            addView(dot)
            addView(label)
        }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#F2091728"))
                setStroke(dp(1), Color.parseColor("#2A5E7A"))
            }
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(dp(190), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }

            addView(miniButton("READ SCREEN", "#32E6FF", "#04101A") {
                expanded = false
                visibility = View.GONE
                JarvisAppCommandRouter.execute(this@JarvisOverlayService, "read screen")
            })
            addView(miniButton("STOP AGENT", "#FF5C77", "#FFFFFF") {
                JarvisActionAgent.stop()
                expanded = false
                visibility = View.GONE
            })
            addView(miniButton("OPEN JARVIS", "#13293F", "#32E6FF") {
                expanded = false
                visibility = View.GONE
                startActivity(
                    Intent(this@JarvisOverlayService, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
            })
            addView(miniButton("CLOSE OVERLAY", "#111D2B", "#9BB7C9") {
                stopSelf()
            })
        }
        expandedPanel = panel

        root.addView(pillRow)
        root.addView(panel)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(14)
            y = dp(140)
        }

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragged = false

        pillRow.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) dragged = true
                    params.x = (startX - dx).coerceAtLeast(0)
                    params.y = (startY + dy).coerceAtLeast(dp(32))
                    runCatching { windowManager.updateViewLayout(root, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) {
                        expanded = !expanded
                        panel.visibility = if (expanded) View.VISIBLE else View.GONE
                    }
                    true
                }
                else -> false
            }
        }

        pillView = root
        pillParams = params
        runCatching { windowManager.addView(root, params) }
    }

    private fun miniButton(text: String, bgHex: String, fgHex: String, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            textSize = 11f
            isAllCaps = false
            setTextColor(Color.parseColor(fgHex))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor(bgHex))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            ).apply {
                bottomMargin = dp(6)
            }
            setOnClickListener { onClick() }
        }

    private fun observeRuntime() {
        serviceScope.launch {
            combine(
                JarvisRuntime.agentState,
                JarvisRuntime.wakeWordRunning,
                JarvisRuntime.pendingConfirmation
            ) { agent, wake, confirm -> Triple(agent, wake, confirm) }.collect { (agent, wake, confirm) ->
                val dotColor = when {
                    confirm != null -> "#FFB020"
                    agent.running -> "#34F5A6"
                    wake -> "#32E6FF"
                    else -> "#6B8AA0"
                }
                (pillDot?.background as? GradientDrawable)?.setColor(Color.parseColor(dotColor))
                pillLabel?.text = when {
                    confirm != null -> "CONFIRM?"
                    agent.running -> agent.mode.title.uppercase()
                    wake -> "LISTENING"
                    else -> "JARVIS"
                }
                updateConfirmationCard(confirm)
            }
        }

        serviceScope.launch {
            JarvisRuntime.overlayHighlight.collect { highlight ->
                if (highlight == null) {
                    removeReticle()
                } else {
                    showReticle(highlight)
                    delay(highlight.durationMs)
                    if (JarvisRuntime.overlayHighlight.value?.id == highlight.id) {
                        removeReticle()
                    }
                }
            }
        }
    }

    private fun updateConfirmationCard(req: PendingConfirmation?) {
        confirmCard?.let { runCatching { windowManager.removeView(it) } }
        confirmCard = null
        if (req == null) return

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#F50B1626"))
                setStroke(dp(2), Color.parseColor("#FFB020"))
            }
            setPadding(dp(16), dp(14), dp(16), dp(14))

            addView(TextView(context).apply {
                text = "SAFETY GATE • CONFIRM ACTION"
                setTextColor(Color.parseColor("#FFB020"))
                textSize = 11f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            })
            addView(TextView(context).apply {
                text = req.question
                setTextColor(Color.parseColor("#F2FAFF"))
                textSize = 13f
                setPadding(0, dp(6), 0, dp(10))
            })

            val actions = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(Button(context).apply {
                    text = "DENY"
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        cornerRadius = dp(10).toFloat()
                        setColor(Color.parseColor("#7A2635"))
                    }
                    layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(8) }
                    setOnClickListener { JarvisRuntime.resolveConfirmation(req.id, false) }
                })
                addView(Button(context).apply {
                    text = "ALLOW ONCE"
                    setTextColor(Color.parseColor("#04101A"))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(10).toFloat()
                        setColor(Color.parseColor("#34F5A6"))
                    }
                    layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                    setOnClickListener { JarvisRuntime.resolveConfirmation(req.id, true) }
                })
            }
            addView(actions)
        }

        val params = WindowManager.LayoutParams(
            resources.displayMetrics.widthPixels - dp(32),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(48)
        }

        confirmCard = card
        runCatching { windowManager.addView(card, params) }
    }

    private fun showReticle(highlight: OverlayHighlight) {
        removeReticle()
        val view = ReticleOverlayView(this, highlight)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        reticleView = view
        runCatching { windowManager.addView(view, params) }
    }

    private fun removeReticle() {
        reticleView?.let { runCatching { windowManager.removeView(it) } }
        reticleView = null
    }

    override fun onDestroy() {
        serviceScope.cancel()
        removeReticle()
        confirmCard?.let { runCatching { windowManager.removeView(it) } }
        confirmCard = null
        pillView?.let { runCatching { windowManager.removeView(it) } }
        pillView = null
        JarvisRuntime.setOverlayRunning(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private class ReticleOverlayView(
        context: Context,
        private val highlight: OverlayHighlight
    ) : View(context) {
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f
            color = Color.parseColor(if (highlight.isRisky) "#FFB020" else "#32E6FF")
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor(if (highlight.isRisky) "#28FFB020" else "#2632E6FF")
        }
        private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#E6061221")
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(if (highlight.isRisky) "#FFD479" else "#B8F6FF")
            textSize = 30f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val rect = RectF(
                highlight.left.toFloat(),
                highlight.top.toFloat(),
                (highlight.left + highlight.width).toFloat(),
                (highlight.top + highlight.height).toFloat()
            )
            canvas.drawRoundRect(rect, 20f, 20f, fillPaint)
            canvas.drawRoundRect(rect, 20f, 20f, strokePaint)

            if (highlight.label.isNotBlank()) {
                val padX = 18f
                val padY = 10f
                val textW = textPaint.measureText(highlight.label)
                val badgeTop = (rect.top - 58f).coerceAtLeast(24f)
                val badgeRect = RectF(
                    rect.left.coerceAtLeast(12f),
                    badgeTop,
                    (rect.left.coerceAtLeast(12f) + textW + padX * 2).coerceAtMost(width - 12f),
                    badgeTop + 48f
                )
                canvas.drawRoundRect(badgeRect, 14f, 14f, badgePaint)
                canvas.drawRoundRect(badgeRect, 14f, 14f, strokePaint)
                canvas.drawText(
                    highlight.label,
                    badgeRect.left + padX,
                    badgeRect.bottom - padY - 6f,
                    textPaint
                )
            }
        }
    }

    companion object {
        const val ACTION_START = "com.jarvis.android.OVERLAY_START"
        const val ACTION_STOP = "com.jarvis.android.OVERLAY_STOP"
    }
}
