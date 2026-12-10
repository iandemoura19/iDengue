package com.idengue.app

import android.app.Activity
import android.net.*
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.*
import java.net.*
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var battery: TextView
    private lateinit var button: Button
    private var callback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var socket: DatagramSocket? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val title = TextView(this).apply { text = "iDengue"; textSize = 40f; gravity = Gravity.CENTER }
        status = TextView(this).apply { textSize = 18f; gravity = Gravity.CENTER }
        battery = TextView(this).apply { textSize = 32f; gravity = Gravity.CENTER }
        button = Button(this).apply { text = "Conectar"; setOnClickListener { connect() } }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(title)
            addView(status)
            addView(battery)
            addView(button, LinearLayout.LayoutParams(-2, -2))
        })
        show("Conecte o celular ao Wi-Fi do drone (TELLO-...) e toque em Conectar")
    }

    private fun show(message: String, level: String = "Bateria: --") = runOnUiThread {
        status.text = message
        battery.text = level
    }

    private fun connect() {
        disconnect()
        show("Procurando o Wi-Fi...")
        val manager = getSystemService(ConnectivityManager::class.java)
        // O Wi-Fi do drone não tem internet, por isso removemos essa exigência
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = talk(network)
        }.also { manager.requestNetwork(request, it) }
    }

    private fun talk(network: Network) {
        socket?.close()
        val s = try {
            DatagramSocket(8889).also { network.bindSocket(it); it.soTimeout = 3000 }
        } catch (e: Exception) {
            show("Erro ao abrir a conexão: ${e.message}")
            return
        }
        socket = s
        thread {
            while (!s.isClosed) {
                try {
                    if (send(s, "command") != "ok") continue
                    while (!s.isClosed) {
                        val level = send(s, "battery?").toIntOrNull()
                        if (level != null) show("Drone conectado", "Bateria: $level%")
                        Thread.sleep(5000)
                    }
                } catch (e: Exception) {
                    if (!s.isClosed) {
                        show("Sem resposta do drone. Confira o Wi-Fi.")
                        Thread.sleep(1000)
                    }
                }
            }
        }
    }

    private fun send(s: DatagramSocket, command: String): String {
        val data = command.toByteArray()
        s.send(DatagramPacket(data, data.size, InetAddress.getByName("192.168.10.1"), 8889))
        val reply = DatagramPacket(ByteArray(1024), 1024)
        s.receive(reply)
        return String(reply.data, 0, reply.length).trim()
    }

    private fun disconnect() {
        socket?.close()
        socket = null
        callback?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }
        callback = null
    }

    override fun onStop() {
        super.onStop()
        disconnect()
        show("Desconectado. Toque em Conectar.")
    }
}
