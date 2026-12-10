package com.penscribe

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout

/**
 * The floating pad's full-screen container. The keyboard window lets its content shrink to
 * fit ("wrap content"), which would make this container only as tall as the pad, leaving no
 * room to drag it up or down. So always take all the height offered.
 */
class PadRoot @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    /** A touch landed outside the pad (in the app underneath). */
    var onOutsideTouch: (() -> Unit)? = null

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_OUTSIDE) {
            onOutsideTouch?.invoke()
            return false
        }
        return super.onTouchEvent(event)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = MeasureSpec.getMode(heightMeasureSpec)
        val height = when (mode) {
            MeasureSpec.AT_MOST ->
                MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(heightMeasureSpec), MeasureSpec.EXACTLY)
            MeasureSpec.UNSPECIFIED ->
                MeasureSpec.makeMeasureSpec(resources.displayMetrics.heightPixels, MeasureSpec.EXACTLY)
            else -> heightMeasureSpec
        }
        super.onMeasure(widthMeasureSpec, height)
    }
}
