// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.audio

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/** Robot 36 images are 320×240 ARGB, the same pixel layout the shared C++ modem and Android use. */
object Pixels {
    const val WIDTH = 320
    const val HEIGHT = 240

    fun image(pixels: IntArray): BufferedImage = BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB).also {
        it.setRGB(0, 0, WIDTH, HEIGHT, pixels, 0, WIDTH)
    }

    fun bitmap(pixels: IntArray): ImageBitmap = image(pixels).toComposeImageBitmap()

    private fun pixels(image: BufferedImage): IntArray = image.getRGB(0, 0, WIDTH, HEIGHT, null, 0, WIDTH)

    /** Letterboxes any picture onto black, like Android's AudioViewModel.fit. */
    fun fit(source: BufferedImage): IntArray {
        val target = BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB)
        val g = target.createGraphics()
        g.color = Color.BLACK; g.fillRect(0, 0, WIDTH, HEIGHT)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        val scale = minOf(WIDTH.toFloat() / source.width, HEIGHT.toFloat() / source.height)
        val w = (source.width * scale).toInt(); val h = (source.height * scale).toInt()
        g.drawImage(source, (WIDTH - w) / 2, (HEIGHT - h) / 2, w, h, null)
        g.dispose()
        return pixels(target)
    }

    fun read(file: File): IntArray = fit(ImageIO.read(file) ?: error("Imagem inválida."))

    fun savePng(pixels: IntArray, file: File) {
        check(ImageIO.write(image(pixels), "png", file)) { "PNG indisponível." }
    }

    /** Same colour bars and ROMA label as the phones' test image. */
    fun testImage(): IntArray {
        val image = BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW, Color.CYAN, Color.MAGENTA, Color.WHITE, Color.DARK_GRAY)
            .forEachIndexed { i, color -> g.color = color; g.fillRect(i * 40, 0, 40, HEIGHT) }
        g.color = Color.BLACK; g.fillRect(36, 80, 248, 80)
        g.color = Color.WHITE; g.font = Font(Font.SANS_SERIF, Font.BOLD, 54)
        g.drawString("ROMA", 72, 140)
        g.dispose()
        return pixels(image)
    }
}
