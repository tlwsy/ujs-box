package com.ujsbox.feature.quzhi

/** Read-only inspection of an ISSC water-device advertisement and query reply. */
object QzxyBtProtocol {
    const val DEVICE_NAME_PREFIX = "KLCXKJ-Water"
    const val ISSC_SERVICE = "49535343-fe7d-4ae5-8fa9-9fafd205e455"
    const val ISSC_WRITE = "49535343-8841-43f4-a8d4-ecbe34729bb3"
    const val ISSC_NOTIFY = "49535343-1e4d-4bd9-ba61-23c647249616"
    fun query(): ByteArray = "#60000480230000a316\n".encodeToByteArray()
    internal fun unwrap(wire: ByteArray): ByteArray? {
        if (wire.size !in 18..131082 || wire.first() != '#'.code.toByte() || wire.last() != 10.toByte()) return null
        val bytes = try { wire.decodeToString(1,wire.lastIndex).hexToByteArray() } catch (_: IllegalArgumentException) { return null }
        if (bytes.size < 8 || bytes[0] != 0x60.toByte() || bytes[3] != 0x80.toByte() || bytes[5] != 0.toByte() || bytes.last() != 0x16.toByte()) return null
        val length = ((bytes[1].toInt() and 255) shl 8) or (bytes[2].toInt() and 255)
        if (length != bytes.size - 5) return null
        if ((3 until bytes.size-2).sumOf { bytes[it].toInt() }.toByte() != bytes[bytes.size-2]) return null
        return bytes
    }
    internal fun accepted(command: Int, wire: ByteArray): Boolean {
        val frame = unwrap(wire) ?: return false
        return frame.size >= 9 && (frame[4].toInt() and 255) == command && frame[6] == 0x80.toByte()
    }
    internal fun collectedRecord(wire: ByteArray): ByteArray? {
        val frame = unwrap(wire) ?: return null
        if (frame.size < 50 || frame[4] != 0x85.toByte() || frame[6] != 0x80.toByte()) return null
        return frame.copyOfRange(7, frame.size - 2)
    }
    enum class DeviceState { IDLE, IN_ORDER, FINISHED_UNCOLLECTED, SETTLING }
    fun queryState(reply: ByteArray): DeviceState? {
        val frame = unwrap(reply) ?: return null
        val size = frame.size - 8
        if (frame[4] != 0x23.toByte() || size < 20 || frame[6] != 0x80.toByte()) return null
        return when (frame[6 + if (size >= 31) 28 else 19].toInt()) {
            0 -> DeviceState.IDLE; 1 -> DeviceState.IN_ORDER; 3 -> DeviceState.FINISHED_UNCOLLECTED; 6 -> DeviceState.SETTLING; else -> null
        }
    }
}
