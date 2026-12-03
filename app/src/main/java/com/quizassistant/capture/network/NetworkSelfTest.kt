package com.quizassistant.capture.network

import android.util.Log
import com.quizassistant.core.telemetry.LogTags
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Phase 2 verification helper that sends real IPv4/UDP packets through Android's
 * network stack into the local TUN interface so Plan A plaintext capture and
 * TLS fallback latencies can be measured end-to-end on a physical device.
 */
object NetworkSelfTest {

    fun sendPlaintextQuestionPacket(openEnded: Boolean = false) {
        val jsonPayload = if (openEnded) {
            """{"event":"question","question":"Türkiye Cumhuriyeti hangi yılda ilan edildi?"}"""
        } else {
            """{"event":"question","question":"Güneş sistemindeki en büyük gezegen hangisidir?","options":["Mars","Jüpiter","Satürn","Venüs"]}"""
        }
        val bytes = jsonPayload.toByteArray(Charsets.UTF_8)
        sendUdpPacket(host = "198.51.100.10", port = 8080, payload = bytes)
        Log.d(LogTags.VPN, "SelfTest dispatched plaintext JSON packet (${bytes.size} bytes)")
    }

    fun sendTlsFallbackPacket() {
        // Minimal TLS 1.2 ClientHello record header (0x16 0x03 0x01) to port 443
        val tlsHeader = byteArrayOf(
            0x16, 0x03, 0x01, 0x00, 0x05,
            0x01, 0x00, 0x00, 0x01, 0x00
        )
        sendUdpPacket(host = "198.51.100.10", port = 443, payload = tlsHeader)
        Log.d(LogTags.VPN, "SelfTest dispatched TLS/443 packet for fallback verification")
    }

    private fun sendUdpPacket(host: String, port: Int, payload: ByteArray) {
        try {
            DatagramSocket().use { socket ->
                val packet = DatagramPacket(payload, payload.size, InetAddress.getByName(host), port)
                socket.send(packet)
            }
        } catch (e: Exception) {
            Log.e(LogTags.VPN, "SelfTest UDP send failed", e)
        }
    }
}
