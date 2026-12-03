package com.quizassistant.capture.network

import java.nio.ByteBuffer

/**
 * Zero-allocation IPv4 + TCP/UDP packet header parser operating directly on the TUN ByteBuffer.
 * Detects TLS ClientHello / HTTPS traffic on the very first packet for sub-5ms fallback to Plan B.
 */
object Ipv4PacketParser {

    const val PROTOCOL_TCP = 6
    const val PROTOCOL_UDP = 17

    data class ParsedPacket(
        val protocol: Int,
        val destPort: Int,
        val srcPort: Int,
        val payloadOffset: Int,
        val payloadLength: Int,
        val isTlsOrEncrypted: Boolean
    )

    fun parse(buffer: ByteArray, length: Int): ParsedPacket? {
        if (length < 20) return null

        val version = (buffer[0].toInt() ushr 4) and 0x0F
        if (version != 4) return null

        val ipHeaderLen = (buffer[0].toInt() and 0x0F) * 4
        if (ipHeaderLen < 20 || length < ipHeaderLen) return null

        val protocol = buffer[9].toInt() and 0xFF

        return when (protocol) {
            PROTOCOL_TCP -> parseTcp(buffer, length, ipHeaderLen)
            PROTOCOL_UDP -> parseUdp(buffer, length, ipHeaderLen)
            else -> null
        }
    }

    private fun parseTcp(buffer: ByteArray, length: Int, ipHeaderLen: Int): ParsedPacket? {
        if (length < ipHeaderLen + 20) return null

        val srcPort = readUInt16(buffer, ipHeaderLen)
        val destPort = readUInt16(buffer, ipHeaderLen + 2)
        val dataOffsetWords = (buffer[ipHeaderLen + 12].toInt() ushr 4) and 0x0F
        val tcpHeaderLen = dataOffsetWords * 4
        val payloadOffset = ipHeaderLen + tcpHeaderLen
        if (tcpHeaderLen < 20 || payloadOffset > length) return null

        val payloadLen = length - payloadOffset
        val isTls = destPort == 443 ||
            srcPort == 443 ||
            isTlsRecordHeader(buffer, payloadOffset, payloadLen)

        return ParsedPacket(
            protocol = PROTOCOL_TCP,
            destPort = destPort,
            srcPort = srcPort,
            payloadOffset = payloadOffset,
            payloadLength = payloadLen,
            isTlsOrEncrypted = isTls
        )
    }

    private fun parseUdp(buffer: ByteArray, length: Int, ipHeaderLen: Int): ParsedPacket? {
        if (length < ipHeaderLen + 8) return null

        val srcPort = readUInt16(buffer, ipHeaderLen)
        val destPort = readUInt16(buffer, ipHeaderLen + 2)
        val payloadOffset = ipHeaderLen + 8
        val payloadLen = (length - payloadOffset).coerceAtLeast(0)

        // QUIC / HTTP3 runs over UDP 443
        val isEncrypted = destPort == 443 || srcPort == 443

        return ParsedPacket(
            protocol = PROTOCOL_UDP,
            destPort = destPort,
            srcPort = srcPort,
            payloadOffset = payloadOffset,
            payloadLength = payloadLen,
            isTlsOrEncrypted = isEncrypted
        )
    }

    /**
     * Checks for TLS Handshake (0x16) or Application Data (0x17) followed by TLS major version 0x03.
     */
    private fun isTlsRecordHeader(buffer: ByteArray, offset: Int, length: Int): Boolean {
        if (length < 3) return false
        val contentType = buffer[offset].toInt() and 0xFF
        val majorVersion = buffer[offset + 1].toInt() and 0xFF
        val minorVersion = buffer[offset + 2].toInt() and 0xFF
        return (contentType == 0x16 || contentType == 0x17) &&
            majorVersion == 0x03 &&
            minorVersion in 0x00..0x04
    }

    private fun readUInt16(buffer: ByteArray, offset: Int): Int {
        return ((buffer[offset].toInt() and 0xFF) shl 8) or (buffer[offset + 1].toInt() and 0xFF)
    }

    fun extractUtf8Payload(buffer: ByteArray, packet: ParsedPacket): String? {
        if (packet.payloadLength <= 0) return null
        return String(buffer, packet.payloadOffset, packet.payloadLength, Charsets.UTF_8)
    }

    @Suppress("unused")
    fun slicePayload(buffer: ByteArray, packet: ParsedPacket): ByteBuffer {
        return ByteBuffer.wrap(buffer, packet.payloadOffset, packet.payloadLength)
    }
}
