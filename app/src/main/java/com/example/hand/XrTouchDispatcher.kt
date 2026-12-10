package com.example.hand

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View

/**
 * Translates normalized XR hand pinch events into genuine Android MotionEvents dispatched
 * through the active root view so pinching clicks Compose UI, window headers, and VNC WebViews.
 */
class XrTouchDispatcher {
  private var downTimeMs = 0L
  private var activeDown = false

  fun dispatchPointerDown(rootView: View?, screenX: Float, screenY: Float) {
    val view = rootView ?: return
    val now = SystemClock.uptimeMillis()
    downTimeMs = now
    activeDown = true
    val ev = MotionEvent.obtain(downTimeMs, now, MotionEvent.ACTION_DOWN, screenX, screenY, 0)
    runCatching { view.dispatchTouchEvent(ev) }
    ev.recycle()
  }

  fun dispatchPointerMove(rootView: View?, screenX: Float, screenY: Float) {
    val view = rootView ?: return
    if (!activeDown) return
    val now = SystemClock.uptimeMillis()
    val ev = MotionEvent.obtain(downTimeMs, now, MotionEvent.ACTION_MOVE, screenX, screenY, 0)
    runCatching { view.dispatchTouchEvent(ev) }
    ev.recycle()
  }

  fun dispatchPointerUp(rootView: View?, screenX: Float, screenY: Float) {
    val view = rootView ?: return
    if (!activeDown) return
    activeDown = false
    val now = SystemClock.uptimeMillis()
    val ev = MotionEvent.obtain(downTimeMs, now, MotionEvent.ACTION_UP, screenX, screenY, 0)
    runCatching { view.dispatchTouchEvent(ev) }
    ev.recycle()
  }
}
