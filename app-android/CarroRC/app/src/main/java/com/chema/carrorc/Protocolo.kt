package com.chema.carrorc

import java.util.UUID

/**
 * Protocolo entre la app y el ESP32. Debe coincidir EXACTAMENTE con carro_ble.ino.
 *
 * App -> carro (característica COMANDO, escritura sin respuesta), 5 bytes:
 *   [0] 0xA5        cabecera
 *   [1] aceleración -100..100  (+ adelante, - atrás)
 *   [2] dirección   -100..100  (+ derecha, - izquierda)
 *   [3] banderas    bit0 = freno, bit1 = ping
 *   [4] secuencia   0..255
 *
 * Carro -> app (característica TELEMETRIA, notificación), 2 bytes:
 *   [0] 0x5A  [1] secuencia del ping que está respondiendo
 */
object Protocolo {
    val SERVICIO: UUID = UUID.fromString("7a1c0001-5e3b-4b8e-9f2a-6c0d4e2b8a10")
    val COMANDO: UUID = UUID.fromString("7a1c0002-5e3b-4b8e-9f2a-6c0d4e2b8a10")
    val TELEMETRIA: UUID = UUID.fromString("7a1c0003-5e3b-4b8e-9f2a-6c0d4e2b8a10")

    /** Descriptor estándar para activar notificaciones. */
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    const val MAGIC_COMANDO: Byte = 0xA5.toByte()
    const val MAGIC_TELEMETRIA: Byte = 0x5A

    const val FLAG_FRENO = 0x01
    const val FLAG_PING = 0x02

    fun paquete(acel: Int, dir: Int, flags: Int, seq: Int): ByteArray = byteArrayOf(
        MAGIC_COMANDO,
        acel.coerceIn(-100, 100).toByte(),
        dir.coerceIn(-100, 100).toByte(),
        (flags and 0xFF).toByte(),
        (seq and 0xFF).toByte(),
    )

    /** Devuelve la secuencia si es una respuesta de ping válida, o null. */
    fun leerPing(datos: ByteArray?): Int? {
        if (datos == null || datos.size < 2 || datos[0] != MAGIC_TELEMETRIA) return null
        return datos[1].toInt() and 0xFF
    }
}
