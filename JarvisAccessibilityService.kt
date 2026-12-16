package com.jarvis.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * फ़ोन का "हाथ": बैक/होम/रीसेंट, लॉक स्क्रीन, स्वाइप, स्क्रॉल और
 * व्हाट्सएप में "Send" बटन दबाना यहीं से होता है।
 */
class JarvisAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null

        /** इस समय तक व्हाट्सएप में Send बटन अपने-आप दबाया जाएगा */
        @Volatile
        var autoSendUntil: Long = 0L
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (System.currentTimeMillis() > autoSendUntil) return
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString()?.startsWith("com.whatsapp") != true) return

        val node = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send").firstOrNull()
            ?: root.findAccessibilityNodeInfosByViewId("com.whatsapp.w4b:id/send").firstOrNull()
            ?: root.findAccessibilityNodeInfosByText("Send").firstOrNull()
            ?: root.findAccessibilityNodeInfosByText("भेजें").firstOrNull()

        if (node != null && click(node)) autoSendUntil = 0L
    }

    private fun click(n: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = n
        while (cur != null) {
            if (cur.isClickable && cur.isEnabled) {
                return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            cur = cur.parent
        }
        return false
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 300) {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        dispatchGesture(gesture, null, null)
    }

    /** लॉक स्क्रीन पर ऊपर स्वाइप (सिर्फ़ "स्वाइप" वाले लॉक के लिए काम करेगा) */
    fun swipeUp() {
        val m = resources.displayMetrics
        swipe(m.widthPixels / 2f, m.heightPixels * 0.85f, m.widthPixels / 2f, m.heightPixels * 0.2f)
    }

    fun scroll(down: Boolean) {
        val m = resources.displayMetrics
        val x = m.widthPixels / 2f
        if (down) swipe(x, m.heightPixels * 0.7f, x, m.heightPixels * 0.3f)
        else swipe(x, m.heightPixels * 0.3f, x, m.heightPixels * 0.7f)
    }
}
