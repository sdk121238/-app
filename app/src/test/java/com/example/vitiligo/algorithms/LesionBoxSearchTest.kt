package com.example.vitiligo.algorithms

import com.example.vitiligo.domain.model.ImagePoint
import kotlin.math.sqrt
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 用边界已知的像素图检验自动框选，覆盖常见干扰与需要交给手动框选的情况。 */
class LesionBoxSearchTest {
    @Test fun `finds a light patch off center on unevenly lit skin`() {
        val image = sample { x, y, shade ->
            val contrast = if (ellipse(x, y, 119, 91, 22, 16) <= 1) 53 else 0
            rgb(148 + shade + contrast, 98 + shade + contrast, 76 + shade + contrast)
        }
        assertCloseTo(image, left = 97, top = 75, right = 142, bottom = 108)
    }

    @Test fun `finds a dark patch beside a bright sticker and an edge shadow`() {
        val image = sample { x, y, shade ->
            when {
                x in 116..171 && y in 12..46 -> if ((x / 5 + y / 5) % 2 == 0) rgb(245, 245, 245) else rgb(15, 15, 15)
                x < 24 -> rgb(77, 48, 33)
                ellipse(x, y, 61, 68, 19, 15) <= 1 -> rgb(90 + shade, 56 + shade, 41 + shade)
                else -> rgb(161 + shade, 110 + shade, 85 + shade)
            }
        }
        assertCloseTo(image, 42, 53, 81, 84, sticker)
    }

    @Test fun `finds a softly edged color patch with almost unchanged brightness`() {
        val image = sample { x, y, shade ->
            val weight = ((1.12 - sqrt(ellipse(x, y, 63, 53, 22, 17))) / 0.30).coerceIn(0.0, 1.0)
            rgb(158 + shade + (weight * 18).toInt(), 107 + shade - (weight * 6).toInt(), 85 + shade)
        }
        assertCloseTo(image, 41, 36, 86, 71)
    }

    @Test fun `does not propose a box around the sticker on plain skin`() {
        val image = sample { x, y, shade ->
            if (x in 116..171 && y in 12..46) rgb(250, 250, 250) else rgb(158 + shade, 107 + shade, 85 + shade)
        }
        assertNull(LesionBoxSearch.find(image, WIDTH, HEIGHT, sticker))
    }

    @Test fun `locates a dark drawing on white paper with a rotated sticker`() {
        val rotated = listOf(ImagePoint(104f, 20f), ImagePoint(143f, 7f), ImagePoint(159f, 54f), ImagePoint(120f, 67f))
        val image = sample { x, y, shade ->
            val color = when {
                x in 119..138 && y in 25..42 -> if ((x + y) % 3 == 0) 8 else 90
                ellipse(x, y, 59, 98, 18, 12) <= 1 -> 25 + shade
                else -> (231 + shade).coerceAtMost(255)
            }
            rgb(color, color, color)
        }
        assertCloseTo(image, 41, 86, 78, 111, rotated)
    }

    @Test fun `does not choose between two equally plausible patches`() {
        val image = sample { x, y, shade ->
            val contrast = if (ellipse(x, y, 48, 76, 17, 14) <= 1 || ellipse(x, y, 131, 76, 17, 14) <= 1) 48 else 0
            rgb(148 + shade + contrast, 98 + shade + contrast, 76 + shade + contrast)
        }
        assertNull(LesionBoxSearch.find(image, WIDTH, HEIGHT, emptyList()))
    }

    @Test fun `rejects a cropped patch and a narrow cast shadow`() {
        val image = sample { x, y, shade ->
            val contrast = if (ellipse(x, y, 6, 60, 21, 17) <= 1 || x in 88..92 && y in 27..106) -45 else 0
            rgb(148 + shade + contrast, 98 + shade + contrast, 76 + shade + contrast)
        }
        assertNull(LesionBoxSearch.find(image, WIDTH, HEIGHT, emptyList()))
    }

    private fun assertCloseTo(image: IntArray, left: Int, top: Int, right: Int, bottom: Int, exclude: List<ImagePoint> = emptyList()) {
        val result = LesionBoxSearch.find(image, WIDTH, HEIGHT, exclude)
        assertNotNull("Expected a suggested box", result)
        val box = requireNotNull(result)
        assertTrue("Target should be enclosed by $box", box.left <= left && box.top <= top && box.right >= right && box.bottom >= bottom)
        val overlap = (right - left) * (bottom - top).toDouble() / ((box.right - box.left) * (box.bottom - box.top))
        assertTrue("Bounding-box IoU=$overlap for $box", overlap >= 0.58)
    }

    private fun sample(pixel: (x: Int, y: Int, shade: Int) -> Int) = IntArray(WIDTH * HEIGHT) { index ->
        val x = index % WIDTH
        val y = index / WIDTH
        pixel(x, y, (x - WIDTH / 2) / 5 + (y - HEIGHT / 2) / 9 + (x * 13 + y * 11) % 5 - 2)
    }

    private fun ellipse(x: Int, y: Int, cx: Int, cy: Int, rx: Int, ry: Int): Double {
        val dx = (x - cx).toDouble() / rx
        val dy = (y - cy).toDouble() / ry
        return dx * dx + dy * dy
    }

    private fun rgb(r: Int, g: Int, b: Int) = (r shl 16) or (g shl 8) or b

    private companion object {
        const val WIDTH = 180
        const val HEIGHT = 136
        val sticker = listOf(ImagePoint(115f, 11f), ImagePoint(173f, 11f), ImagePoint(173f, 48f), ImagePoint(115f, 48f))
    }
}
