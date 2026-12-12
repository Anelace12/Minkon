package eu.kanade.tachiyomi.util.image

import android.graphics.Bitmap
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ToneCurveLutTest {
    @Test
    fun android12And12LUseTheDecoderUntilRuntimeShaderIsAvailable() {
        for (api in listOf(26, 30, 31, 32)) assertTrue(ToneCurveLut.appliesAtDecode(api))
        for (api in listOf(33, 34, 35, 36)) assertFalse(ToneCurveLut.appliesAtDecode(api))
    }

    @Test
    fun softwarePagesPreserveAlphaAndChangeMidtonesOnTheWritableBitmapOnly() {
        for (mutable in listOf(true, false)) {
            val original = page(mutable)
            val output = if (mutable) original else page(true)
            if (!mutable) every { original.copy(Bitmap.Config.ARGB_8888, true) } returns output
            every { output.getPixels(any(), 0, 3, 0, 0, 3, 1) } answers {
                intArrayOf(0xff000000.toInt(), 0x7f4080c0, -1).copyInto(firstArg())
            }
            assertSame(output, ToneCurveLut.apply(original, 2f))
            verify(exactly = 1) {
                output.setPixels(match { it.contentEquals(intArrayOf(0xff000000.toInt(), 0x7f104091, -1)) }, 0, 3, 0, 0, 3, 1)
            }
            verify(exactly = 0) { original.recycle() }
            if (mutable) {
                verify(exactly = 0) { original.copy(any(), any()) }
            } else {
                verify(exactly = 0) { original.setPixels(any(), any(), any(), any(), any(), any(), any()) }
            }
        }
    }

    @Test
    fun skipNeutralAndInvalidGammaAndDiscardOnlyTheCopyOnFailure() {
        val input = page(false)
        val copy = page(true)
        every { input.copy(Bitmap.Config.ARGB_8888, true) } returns copy
        for (value in listOf(1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertSame(input, ToneCurveLut.apply(input, value))
        }
        verify(exactly = 0) { input.copy(any(), any()) }
        every { copy.getPixels(any(), 0, 3, 0, 0, 3, 1) } throws IllegalStateException()
        assertThrows(IllegalStateException::class.java) { ToneCurveLut.apply(input, 2f) }
        verify(exactly = 1) { copy.recycle() }
        verify(exactly = 0) { input.recycle() }
    }

    private fun page(mutable: Boolean) = mockk<Bitmap>(relaxed = true) {
        every { config } returns Bitmap.Config.ARGB_8888
        every { width } returns 3
        every { height } returns 1
        every { isMutable } returns mutable
        every { isRecycled } returns false
    }
}
