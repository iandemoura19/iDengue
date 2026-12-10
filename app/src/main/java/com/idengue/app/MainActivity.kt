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
    private lateinit var stickData: TextView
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
    @Volatile private var speedLevel = 0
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
        flightData = label("Vel. 0,0 m/s   Altura 0,0 m")
        takeoff = icon(R.drawable.ic_takeoff, "Decolar") { if (flying) fly("land", false) else hint("Segure para decolar") }
        takeoff.setOnLongClickListener { if (!flying) fly("takeoff", true); true }
        val emergency = button("Emergência") { hint("Segure para desligar os motores") }
        emergency.setTextColor(Color.RED)
        emergency.setOnLongClickListener { fly("emergency", false); true }

        val root = FrameLayout(this).apply { setBackgroundColor(0xFF101820.toInt()) }
        fun place(view: View, gravity: Int, w: Int = -2, h: Int = -2) {
            val params = FrameLayout.LayoutParams(w, h, gravity)
            params.setMargins(dp(32), dp(12), dp(32), dp(12))
            root.addView(view, params)
        }
        lateinit var shutter: ImageButton
        lateinit var mode: ImageButton
        shutter = icon(R.drawable.ic_takephoto, "Capturar") {
            if (videoMode) {
                recording = !recording
                hint(if (recording) "Gravando (simulação)" else "Gravação parada")
            } else hint("Foto (simulação)")
        }
        mode = icon(R.drawable.ic_foto, "Modo foto ou vídeo") {
            videoMode = !videoMode
            recording = false
            mode.setImageResource(if (videoMode) R.drawable.ic_video else R.drawable.ic_foto)
            shutter.setImageResource(if (videoMode) R.drawable.ic_recordvideo else R.drawable.ic_takephoto)
            hint(if (videoMode) "Modo vídeo" else "Modo foto")
        }
        fun column(vararg views: View) = row(*views).apply { orientation = LinearLayout.VERTICAL }
        lateinit var speed: Button
        speed = button("Vel: lenta") {
            speedLevel = (speedLevel + 1) % 3
            val name = arrayOf("lenta", "média", "alta")[speedLevel]
            speed.text = "Vel: $name"
            hint("Velocidade $name")
        }
        place(column(icon(R.drawable.ic_settings, "Ajustes") { hint("Ajustes: em breve") },
            button("Modos") { chooseMode() }, speed), Gravity.TOP or Gravity.START)
        val bar = row(status, battery, flightData).apply { setBackgroundColor(0x66000000) }
        place(bar, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        place(column(mode, shutter, icon(R.drawable.ic_gallery, "Galeria") { hint("Galeria: em breve") }),
            Gravity.TOP or Gravity.END)
        place(info, Gravity.CENTER)
        place(Stick(this, R.drawable.ic_left_joystick) { x, y -> yaw = x; lift = y; showSticks() }, Gravity.BOTTOM or Gravity.START, dp(160), dp(160))
        place(Stick(this, R.drawable.ic_right_joystick) { x, y -> roll = x; pitch = y; showSticks() }, Gravity.BOTTOM or Gravity.END, dp(160), dp(160))
        stickData = label("Subir 0  Girar 0  |  Frente 0  Lado 0").apply {
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
        }
        place(column(row(button("Conectar") { connect() }, takeoff, emergency), stickData),
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        setContentView(root)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        @Suppress("DEPRECATION")
        if (hasFocus) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }

    private fun hint(message: String) { info.text = message }

    private fun showSticks() {
        stickData.text = "Subir $lift  Girar $yaw  |  Frente $pitch  Lado $roll"
    }

    private fun fly(command: String, nowFlying: Boolean) {
        flying = nowFlying
        takeoff.setImageResource(if (flying) R.drawable.ic_landing else R.drawable.ic_takeoff)
        takeoff.contentDescription = if (flying) "Pousar" else "Decolar"
        if (connected) queue.add(command)
        hint(if (connected) "Enviado: $command" else "Demonstração: $command")
    }

    private fun chooseMode() {
        val names = arrayOf("Flip", "Giro 360° (em breve)", "Círculo (em breve)")
        android.app.AlertDialog.Builder(this).setTitle("Modos de voo").setItems(names) { _, i ->
            if (i == 0) chooseFlip() else hint(names[i])
        }.show()
    }

    // O drone envia velocidade e altura pela porta 8890
    private fun listenState(network: Network) {
        telemetry?.close()
        val s = try {
            DatagramSocket(8890).also { network.bindSocket(it) }
        } catch (e: Exception) {
            return
        }
        telemetry = s
        thread {
            val packet = DatagramPacket(ByteArray(1024), 1024)
            while (!s.isClosed) {
                try {
                    packet.length = 1024
                    s.receive(packet)
                    val values = String(packet.data, 0, packet.length).split(';').associate {
                        it.substringBefore(':').trim() to (it.substringAfter(':', "").toFloatOrNull() ?: 0f)
                    }
                    val speed = hypot(values["vgx"] ?: 0f, values["vgy"] ?: 0f) / 10f
                    val height = (values["h"] ?: 0f) / 100f
                    runOnUiThread { flightData.text = "Vel. %.1f m/s   Altura %.1f m".format(speed, height) }
                } catch (e: Exception) {
                    if (!s.isClosed) Thread.sleep(200)
                }
            }
        }
    }

    private fun chooseFlip() {
        val names = arrayOf("Frente", "Trás", "Esquerda", "Direita")
        val codes = arrayOf("f", "b", "l", "r")
        android.app.AlertDialog.Builder(this).setTitle("Flip").setItems(names) { _, i ->
            if (connected) queue.add("flip ${codes[i]}")
            hint("Flip: ${names[i]}")
        }.show()
    }

    private fun connect() {
        disconnect()
        status.text = "Procurando o Wi-Fi..."
        val manager = getSystemService(ConnectivityManager::class.java)
        // O Wi-Fi do drone não tem internet, por isso removemos essa exigência
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                listenState(network)
                talk(network)
            }
        }.also { manager.requestNetwork(request, it) }
    }

    private fun talk(network: Network) {
        socket?.close()
        val s = try {
            DatagramSocket(8889).also { network.bindSocket(it) }
        } catch (e: Exception) {
            runOnUiThread { status.text = "Erro: ${e.message}" }
            return
        }
        socket = s
        connected = false
        queue.clear()
        thread {
            while (!s.isClosed) {
                try {
                    val reply = DatagramPacket(ByteArray(1024), 1024)
                    s.receive(reply)
                    val text = String(reply.data, 0, reply.length).trim()
                    lastReply = System.currentTimeMillis()
                    connected = true
                    runOnUiThread {
                        status.text = "Drone conectado"
                        text.toIntOrNull()?.let { battery.text = "Bateria: $it%" }
                    }
                } catch (e: Exception) {
                    if (!s.isClosed) Thread.sleep(200)
                }
            }
        }
        thread {
            var tick = 0
            while (!s.isClosed) {
                try {
                    if (connected && System.currentTimeMillis() - lastReply > 12000) {
                        connected = false
                        runOnUiThread { status.text = "Sem resposta do drone" }
                    }
                    if (!connected) {
                        if (tick % 10 == 0) send(s, "command")
                    } else {
                        queue.poll()?.let { send(s, it) }
                        val limit = intArrayOf(30, 60, 100)[speedLevel]
                        send(s, "rc ${roll * limit / 100} ${pitch * limit / 100} ${lift * limit / 100} ${yaw * limit / 100}")
                        if (tick % 50 == 0) send(s, "battery?")
                    }
                } catch (e: Exception) {
                    if (!s.isClosed) runOnUiThread { status.text = "Falha no envio. Confira o Wi-Fi." }
                }
                tick++
                Thread.sleep(100)
            }
        }
    }

    private fun send(s: DatagramSocket, command: String) {
        val data = command.toByteArray()
        s.send(DatagramPacket(data, data.size, InetAddress.getByName("192.168.10.1"), 8889))
    }

    private fun disconnect() {
        socket?.close()
        socket = null
        telemetry?.close()
        telemetry = null
        connected = false
        callback?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }
        callback = null
    }

    override fun onStop() {
        super.onStop()
        recording = false
        disconnect()
        status.text = "Modo demonstração"
        battery.text = "Bateria: --"
    }
}
