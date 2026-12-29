/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player

import android.graphics.Bitmap
import android.view.TextureView
import app.opentv.core.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.math.roundToInt

/**
 * Захватывает края кадра с [TextureView] и отправляет RGB-цвета напрямую в WLED
 * (по умолчанию UDP Raw на 192.168.1.28:19446, П-образная раскладка 126 LED
 * от правого нижнего угла против часовой стрелки).
 */
class WledSender(
    private val settings: AppSettings,
    private val scope: CoroutineScope,
    private val onStats: ((fps: Int, lastOk: Boolean) -> Unit)? = null,
) {
    private var job: Job? = null
    private var socket: DatagramSocket? = null
    private var sampleBitmap: Bitmap? = null
    private var prevRgb: FloatArray = FloatArray(0)
    private var ddpSeq: Byte = 1

    fun start(textureViewProvider: () -> TextureView?) {
        stop()
        job = scope.launch(Dispatchers.Default) {
            var frameCount = 0
            var fpsWindowStart = System.currentTimeMillis()
            while (isActive) {
                if (!settings.ambilightWledEnabled.value) {
                    delay(250)
                    continue
                }
                val startNs = System.nanoTime()
                val fpsCap = settings.ambilightFpsLimit.value.coerceIn(5, 60)
                val intervalMs = (1000L / fpsCap).coerceAtLeast(16L)

                val tv = textureViewProvider()
                val sent = if (tv != null && tv.isAvailable && tv.width > 0 && tv.height > 0) {
                    sendFrameFrom(tv)
                } else {
                    false
                }

                frameCount++
                val now = System.currentTimeMillis()
                if (now - fpsWindowStart >= 1000L) {
                    onStats?.invoke(frameCount, sent)
                    frameCount = 0
                    fpsWindowStart = now
                }

                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                val sleepMs = (intervalMs - elapsedMs).coerceAtLeast(1L)
                delay(sleepMs)
            }
        }
    }

    fun stop(sendBlack: Boolean = true) {
        job?.cancel()
        job = null
        if (sendBlack && settings.ambilightWledEnabled.value) {
            val total = totalLeds()
            val host = settings.ambilightWledHost.value
            val port = settings.ambilightWledPort.value
            val protocol = settings.ambilightProtocol.value
            scope.launch(Dispatchers.IO) {
                sendRawPacket(ByteArray(total * 3), host, port, protocol)
            }
        }
        runCatching { socket?.close() }
        socket = null
        sampleBitmap?.recycle()
        sampleBitmap = null
    }

    /** Тестовый пакет для проверки связи и порядка цветов прямо из настроек. */
    fun sendTestColor(r: Int, g: Int, b: Int) {
        val total = totalLeds()
        val host = settings.ambilightWledHost.value
        val port = settings.ambilightWledPort.value
        val protocol = settings.ambilightProtocol.value
        val order = settings.ambilightColorOrder.value
        val bri = settings.ambilightBrightness.value.coerceIn(0, 255) / 255f
        val payload = ByteArray(total * 3)
        for (i in 0 until total) {
            writeOrderedRgb(
                payload,
                i * 3,
                (r * bri).roundToInt().coerceIn(0, 255),
                (g * bri).roundToInt().coerceIn(0, 255),
                (b * bri).roundToInt().coerceIn(0, 255),
                order,
            )
        }
        scope.launch(Dispatchers.IO) {
            sendRawPacket(payload, host, port, protocol)
        }
    }

    private fun totalLeds(): Int =
        (settings.ambilightRightLeds.value + settings.ambilightTopLeds.value + settings.ambilightLeftLeds.value)
            .coerceAtLeast(1)

    private fun sendFrameFrom(tv: TextureView): Boolean {
        val sampleW = 64
        val sampleH = 36
        val bmp = sampleBitmap?.takeIf { it.width == sampleW && it.height == sampleH && !it.isRecycled }
            ?: Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888).also {
                sampleBitmap?.recycle()
                sampleBitmap = it
            }

        return runCatching {
            val captured = tv.getBitmap(bmp) ?: return false
            val pixels = IntArray(sampleW * sampleH)
            captured.getPixels(pixels, 0, sampleW, 0, 0, sampleW, sampleH)

            var topY = 0
            var bottomY = sampleH - 1
            if (settings.ambilightCropBlackBars.value) {
                topY = detectTopBar(pixels, sampleW, sampleH)
                bottomY = detectBottomBar(pixels, sampleW, sampleH, topY)
            }

            val rightN = settings.ambilightRightLeds.value.coerceAtLeast(0)
            val topN = settings.ambilightTopLeds.value.coerceAtLeast(0)
            val leftN = settings.ambilightLeftLeds.value.coerceAtLeast(0)
            val total = (rightN + topN + leftN).coerceAtLeast(1)

            if (prevRgb.size != total * 3) prevRgb = FloatArray(total * 3)
            val alpha = settings.ambilightSmoothing.value.coerceIn(0.05f, 1.0f)
            val bri = settings.ambilightBrightness.value.coerceIn(0, 255) / 255f
            val order = settings.ambilightColorOrder.value
            val out = ByteArray(total * 3)
            val depthX = (sampleW / 8).coerceAtLeast(2)
            val depthY = ((bottomY - topY + 1) / 6).coerceAtLeast(2)

            var idx = 0
            // 1. Правая сторона: снизу вверх (от правого нижнего угла к правому верхнему)
            for (i in 0 until rightN) {
                val t = if (rightN <= 1) 0.5f else i.toFloat() / (rightN - 1)
                val y = (bottomY - t * (bottomY - topY)).roundToInt().coerceIn(topY, bottomY)
                val c = avgRect(pixels, sampleW, sampleW - depthX, sampleW - 1, y - 1, y + 1, topY, bottomY)
                idx = writeSmoothed(out, idx, c, alpha, bri, order)
            }
            // 2. Верхняя сторона: справа налево (от правого верхнего угла к левому верхнему)
            for (i in 0 until topN) {
                val t = if (topN <= 1) 0.5f else i.toFloat() / (topN - 1)
                val x = ((sampleW - 1) - t * (sampleW - 1)).roundToInt().coerceIn(0, sampleW - 1)
                val c = avgRect(pixels, sampleW, x - 1, x + 1, topY, (topY + depthY - 1).coerceAtMost(bottomY), topY, bottomY)
                idx = writeSmoothed(out, idx, c, alpha, bri, order)
            }
            // 3. Левая сторона: сверху вниз (от левого верхнего угла к левому нижнему)
            for (i in 0 until leftN) {
                val t = if (leftN <= 1) 0.5f else i.toFloat() / (leftN - 1)
                val y = (topY + t * (bottomY - topY)).roundToInt().coerceIn(topY, bottomY)
                val c = avgRect(pixels, sampleW, 0, depthX - 1, y - 1, y + 1, topY, bottomY)
                idx = writeSmoothed(out, idx, c, alpha, bri, order)
            }

            sendRawPacket(
                out,
                settings.ambilightWledHost.value,
                settings.ambilightWledPort.value,
                settings.ambilightProtocol.value,
            )
        }.getOrDefault(false)
    }

    private fun writeSmoothed(
        out: ByteArray,
        ledIndex: Int,
        rgb: IntArray,
        alpha: Float,
        bri: Float,
        order: String,
    ): Int {
        val base = ledIndex * 3
        val sr = prevRgb[base] + (rgb[0] - prevRgb[base]) * alpha
        val sg = prevRgb[base + 1] + (rgb[1] - prevRgb[base + 1]) * alpha
        val sb = prevRgb[base + 2] + (rgb[2] - prevRgb[base + 2]) * alpha
        prevRgb[base] = sr
        prevRgb[base + 1] = sg
        prevRgb[base + 2] = sb

        writeOrderedRgb(
            out,
            base,
            (sr * bri).roundToInt().coerceIn(0, 255),
            (sg * bri).roundToInt().coerceIn(0, 255),
            (sb * bri).roundToInt().coerceIn(0, 255),
            order,
        )
        return ledIndex + 1
    }

    private fun writeOrderedRgb(out: ByteArray, base: Int, r: Int, g: Int, b: Int, order: String) {
        when (order) {
            "GRB" -> {
                out[base] = g.toByte(); out[base + 1] = r.toByte(); out[base + 2] = b.toByte()
            }
            "BRG" -> {
                out[base] = b.toByte(); out[base + 1] = r.toByte(); out[base + 2] = g.toByte()
            }
            else -> {
                out[base] = r.toByte(); out[base + 1] = g.toByte(); out[base + 2] = b.toByte()
            }
        }
    }

    private fun avgRect(
        pixels: IntArray,
        w: Int,
        x0: Int,
        x1: Int,
        y0: Int,
        y1: Int,
        minY: Int,
        maxY: Int,
    ): IntArray {
        val sx0 = x0.coerceIn(0, w - 1)
        val sx1 = x1.coerceIn(sx0, w - 1)
        val sy0 = y0.coerceIn(minY, maxY)
        val sy1 = y1.coerceIn(sy0, maxY)
        var r = 0L; var g = 0L; var b = 0L; var n = 0L
        for (y in sy0..sy1) {
            val row = y * w
            for (x in sx0..sx1) {
                val p = pixels[row + x]
                r += (p ushr 16) and 0xFF
                g += (p ushr 8) and 0xFF
                b += p and 0xFF
                n++
            }
        }
        return if (n == 0L) intArrayOf(0, 0, 0) else intArrayOf((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    private fun detectTopBar(pixels: IntArray, w: Int, h: Int): Int {
        val maxCrop = h / 4
        var y = 0
        while (y < maxCrop && rowLuma(pixels, w, y) < 12) y++
        return y
    }

    private fun detectBottomBar(pixels: IntArray, w: Int, h: Int, topY: Int): Int {
        val minBottom = (h - 1 - h / 4).coerceAtLeast(topY + 4)
        var y = h - 1
        while (y > minBottom && rowLuma(pixels, w, y) < 12) y--
        return y
    }

    private fun rowLuma(pixels: IntArray, w: Int, y: Int): Int {
        val row = y * w
        var sum = 0
        for (x in 0 until w step 2) {
            val p = pixels[row + x]
            sum += ((p ushr 16) and 0xFF) * 3 + ((p ushr 8) and 0xFF) * 6 + (p and 0xFF)
        }
        return sum / ((w / 2) * 10).coerceAtLeast(1)
    }

    private fun sendRawPacket(rgb: ByteArray, host: String, port: Int, protocol: String): Boolean {
        if (host.isBlank() || port !in 1..65535) return false
        return runCatching {
            val sock = socket ?: DatagramSocket().also { socket = it }
            val address = InetAddress.getByName(host.trim())
            val data = if (protocol == "DDP") wrapDdp(rgb) else rgb
            sock.send(DatagramPacket(data, data.size, address, port))
            true
        }.getOrDefault(false)
    }

    private fun wrapDdp(rgb: ByteArray): ByteArray {
        val out = ByteArray(10 + rgb.size)
        out[0] = 0x41 // v1 + push
        out[2] = ddpSeq++
        if (ddpSeq > 15) ddpSeq = 1
        out[3] = 0x01 // RGB data type
        out[8] = ((rgb.size ushr 8) and 0xFF).toByte()
        out[9] = (rgb.size and 0xFF).toByte()
        System.arraycopy(rgb, 0, out, 10, rgb.size)
        return out
    }
}
