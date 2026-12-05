package com.webapp.edithai.clash.desktop

import com.webapp.edithai.clash.vision.IntArrayFrame
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

object Frames {
    /** Decodes a PNG screenshot into the pixel format the (shared, tested) vision code reads. Null if unreadable. */
    fun decode(png: ByteArray): IntArrayFrame? {
        val img = runCatching { ImageIO.read(ByteArrayInputStream(png)) }.getOrNull() ?: return null
        val w = img.width
        val h = img.height
        val px = IntArray(w * h)
        img.getRGB(0, 0, w, h, px, 0, w)
        return IntArrayFrame(w, h, px)
    }
}
