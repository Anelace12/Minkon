package eu.kanade.tachiyomi.util.benchmark

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path

/** Original geometric comic panels. No external artwork, fonts or network inputs. */
internal fun drawBenchmarkSample(): Bitmap {
    val image = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
    image.setHasAlpha(false)
    val canvas = Canvas(image)
    val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    canvas.drawColor(Color.WHITE)

    fun ink(gray: Int, stroke: Float = 0f) {
        pen.color = Color.rgb(gray, gray, gray)
        pen.style = if (stroke == 0f) Paint.Style.FILL else Paint.Style.STROKE
        pen.strokeWidth = stroke
    }

    // Large panel: a cat looking across a halftone rooftop.
    canvas.save()
    canvas.clipRect(22f, 22f, 578f, 480f)
    ink(145)
    for (row in 0..75) for (col in 0..95) {
        val x = 22f + col * 6 + (row % 2) * 3
        val y = 22f + row * 6
        canvas.drawCircle(x, y, 0.55f + row * 0.015f, pen)
    }
    ink(28)
    for (i in 0..11) {
        val x = 12f + 52f * i
        val y = 250f + (i * 43 % 77)
        canvas.drawRect(x, y, x + 42, 480f, pen)
    }
    ink(255)
    for (row in 0..4) for (col in 0..20) {
        canvas.drawRect(25f + 26 * col, 343f + 17 * row, 31f + 26 * col, 350f + 17 * row, pen)
    }
    val roof = Path().apply {
        moveTo(0f, 468f); lineTo(0f, 431f); lineTo(600f, 368f); lineTo(600f, 480f); close()
    }
    ink(248)
    canvas.drawPath(roof, pen)
    ink(25, 4f)
    canvas.drawPath(roof, pen)
    val cat = Path().apply {
        moveTo(247f, 409f)
        cubicTo(227f, 356f, 252f, 320f, 263f, 300f)
        lineTo(251f, 242f); lineTo(292f, 269f)
        quadTo(317f, 262f, 336f, 271f)
        lineTo(370f, 241f); lineTo(362f, 304f)
        quadTo(377f, 334f, 342f, 352f)
        quadTo(357f, 374f, 356f, 399f)
        quadTo(308f, 419f, 247f, 409f)
        close()
    }
    ink(255)
    canvas.drawPath(cat, pen)
    ink(18, 4f)
    canvas.drawPath(cat, pen)
    ink(18)
    canvas.drawOval(282f, 296f, 292f, 313f, pen)
    canvas.drawOval(331f, 295f, 341f, 312f, pen)
    ink(18, 1.3f)
    for (i in 0..2) {
        canvas.drawLine(275f, 320f + i * 4, 221f, 309f + i * 12, pen)
        canvas.drawLine(341f, 319f + i * 4, 396f, 302f + i * 12, pen)
    }
    canvas.restore()

    // Small panels stress curves, off-axis line pairs and regularly spaced dot fields.
    canvas.save()
    canvas.clipRect(22f, 499f, 289f, 778f)
    ink(30, 1.5f)
    for (i in 0..30) canvas.drawLine(41f + i * 11, 499f, 92f, 777f, pen)
    ink(255)
    canvas.drawCircle(171f, 626f, 81f, pen)
    for (i in 0..8) {
        ink(20, if (i % 3 == 0) 3f else 1f)
        canvas.drawCircle(171f, 626f, 12f + i * 8, pen)
    }
    canvas.restore()
    canvas.save()
    canvas.clipRect(308f, 499f, 578f, 778f)
    for (row in 0..43) {
        ink(20 + row * 3)
        for (col in 0..45) {
            canvas.drawCircle(309f + col * 6 + (row % 2) * 3, 500f + row * 6, 0.5f + col * 0.045f, pen)
        }
    }
    canvas.restore()
    ink(18, 4f)
    canvas.drawRect(22f, 22f, 578f, 480f, pen)
    canvas.drawRect(22f, 499f, 289f, 778f, pen)
    canvas.drawRect(308f, 499f, 578f, 778f, pen)
    return image
}
