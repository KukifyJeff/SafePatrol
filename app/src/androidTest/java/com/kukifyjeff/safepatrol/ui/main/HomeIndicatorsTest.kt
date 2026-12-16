package com.kukifyjeff.safepatrol.ui.main

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kukifyjeff.safepatrol.R
import com.kukifyjeff.safepatrol.databinding.ActivityHomeBinding
import com.kukifyjeff.safepatrol.databinding.ItemRoundOverviewBinding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeIndicatorsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_SafePatrol)

    @Test
    fun roundSegmentsMatchEveryRoundAndFrequency() {
        instrumentation.runOnMainSync {
            for (count in listOf(4, 2, 1)) {
                val card = ItemRoundOverviewBinding.inflate(LayoutInflater.from(context))
                val segments = card.roundIndicator
                createRoundSegments(segments, count)
                assertEquals(count, segments.childCount)

                for (current in 1..count) {
                    updateRoundSegments(segments, current)
                    for (index in 0 until count) {
                        val color = when {
                            index + 1 < current -> R.color.outline
                            index + 1 == current -> R.color.blue_primary
                            else -> R.color.outline_variant
                        }
                        assertEquals(
                            ContextCompat.getColor(context, color),
                            segments.getChildAt(index).backgroundTintList!!.defaultColor
                        )
                        val params = segments.getChildAt(index).layoutParams as LinearLayout.LayoutParams
                        assertEquals(1f, params.weight, 0f)
                        if (index > 0) assertNotEquals(0, params.marginStart)
                    }
                }
            }
        }
    }

    @Test
    fun inspectionProgressHasNoGapOrEndMarker() {
        instrumentation.runOnMainSync {
            val binding = ActivityHomeBinding.inflate(LayoutInflater.from(context))
            val indicator = binding.progressRound
            assertEquals(0, indicator.indicatorTrackGapSize)
            assertEquals(0, indicator.trackStopIndicatorSize)

            indicator.setIndicatorColor(Color.BLUE)
            indicator.trackColor = Color.LTGRAY
            val width = 400
            indicator.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(40, View.MeasureSpec.EXACTLY)
            )
            indicator.layout(0, 0, width, 40)
            val drawable = requireNotNull(indicator.progressDrawable)
            drawable.setBounds(0, 0, width, 40)
            drawable.setVisible(true, false)

            fun render(progress: Int): Bitmap {
                indicator.setProgressCompat(progress, false)
                drawable.jumpToCurrentState()
                return Bitmap.createBitmap(width, 40, Bitmap.Config.ARGB_8888).also {
                    drawable.draw(Canvas(it))
                }
            }

            val empty = render(0)
            val centerY = 40 - indicator.trackThickness / 2
            assertEquals(Color.LTGRAY, empty.getPixel(200, centerY))
            assertEquals(Color.LTGRAY, empty.getPixel(390, centerY))

            val half = render(50)
            assertEquals(Color.BLUE, half.getPixel(100, centerY))
            assertEquals(Color.LTGRAY, half.getPixel(300, centerY))
            assertEquals(Color.LTGRAY, half.getPixel(390, centerY))
            for (x in 195..205) assertEquals(255, Color.alpha(half.getPixel(x, centerY)))

            val full = render(100)
            assertEquals(Color.BLUE, full.getPixel(200, centerY))
            assertEquals(Color.BLUE, full.getPixel(390, centerY))
        }
    }
}
