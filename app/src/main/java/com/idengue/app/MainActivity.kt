package com.idengue.app

import android.app.Activity
import android.content.Context
import android.graphics.*
import android.net.*
import android.os.Bundle
import android.view.*
import android.widget.*
import java.net.*
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread
import kotlin.math.*

class Stick(context: Context, image: Int, private val onMove: (Int, Int) -> Unit) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var x0 = 0f
    private var y0 = 0f
    private val base = context.getDrawable(image)!!.apply { alpha = 150 }

    override fun onDraw(canvas: Canvas) {
        val c = width / 2f
        val r = width * 0.32f
        base.setBounds(0, 0, width, height)
        base.draw(canvas)
        paint.color = 0xCC26C6A0.toInt()
        canvas.drawCircle(c + x0 * r, c - y0 * r, width * 0.17f, paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val released = e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL
        val c = width / 2f
        val r = width * 0.32f
        var x = if (released) 0f else (e.x - c) / r
        var y = if (released) 0f else (c - e.y) / r
        val size = hypot(x, y)
        if (size > 1f) { x /= size; y /= size }
        x0 = x
        y0 = y
        onMove((x * 100).roundToInt(), (y * 100).roundToInt())
        invalidate()
        return true
    }
}

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var battery: TextView
    private lateinit var info: TextView
    private lateinit var takeoff: ImageButton
    private var callback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var connected = false
    @Volatile private var lastReply = 0L
    @Volatile private var roll = 0
    @Volatile private var pitch = 0
    @Volatile private var lift = 0
    @Volatile private var yaw = 0
    private val queue = ConcurrentLinkedQueue<String>()
    private var flying = false
    private var videoMode = false
    private var recording = false
    private var telemetry: DatagramSocket? = null
    private lateinit var flightData: TextView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(value: String) = TextView(this).apply {
        text = value
        textSize = 16f
        setTextColor(Color.WHITE)
        setPadding(dp(8), dp(8), dp(8), dp(8))
    }

    private fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = value
        setOnClickListener { action() }
    }

    private fun icon(image: Int, name: String, action: () -> Unit) = ImageButton(this).apply {
        setImageResource(image)
        contentDescription = name
        background = null
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(8), dp(8), dp(8), dp(8))
        layoutParams = LinearLayout.LayoutParams(dp(56), dp(56))
        setOnClickListener { action() }
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        gravity = Gravity.CENTER
        views.forEach { addView(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        status = label("Modo demonstração")
        battery = label("Bateria: --")
        info = label("Câmera (sem sinal)")
        flightData
