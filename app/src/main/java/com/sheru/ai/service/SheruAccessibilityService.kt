package com.sheru.ai.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class SheruAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: SheruAccessibilityService? = null
        @Volatile
        private var armedWhatsAppSendUntil = 0L

        fun armWhatsAppAutoSend(timeoutMs: Long = 12000L) {
            armedWhatsAppSendUntil = System.currentTimeMillis() + timeoutMs
        }

        fun isReady(): Boolean = instance != null
    }

    private val handler = Handler(Looper.getMainLooper())
    private var autoSwipeRunnable: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val now = System.currentTimeMillis()
        if (now > armedWhatsAppSendUntil) return

        val pkg = event.packageName?.toString().orEmpty()
        if (pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b") {
            handler.postDelayed({ tryClickWhatsAppSend(pkg) }, 450)
        }
    }

    private fun tryClickWhatsAppSend(pkg: String) {
        if (System.currentTimeMillis() > armedWhatsAppSendUntil) return
        val root = rootInActiveWindow ?: return

        val sendIds = listOf("$pkg:id/send", "com.whatsapp:id/send", "com.whatsapp.w4b:id/send")
        for (id in sendIds) {
            val nodes = root.findAccessibilityNodeInfosByViewId(id)
            if (!nodes.isNullOrEmpty()) {
                for (n in nodes) {
                    if (n.isVisibleToUser && n.isEnabled) {
                        n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        armedWhatsAppSendUntil = 0L
                        return
                    }
                }
            }
        }

        val byDesc = findNodeByTextOrDesc(root, listOf("send", "भेजें"))
        if (byDesc != null && clickSelfOrParent(byDesc)) {
            armedWhatsAppSendUntil = 0L
        }
    }

    fun swipeVertical(up: Boolean): Boolean {
        val dm = resources.displayMetrics
        val cx = dm.widthPixels / 2f
        val startY = if (up) dm.heightPixels * 0.78f else dm.heightPixels * 0.25f
        val endY = if (up) dm.heightPixels * 0.22f else dm.heightPixels * 0.78f
        val path = Path().apply {
            moveTo(cx, startY)
            lineTo(cx, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun doubleTapCenter(): Boolean {
        val dm = resources.displayMetrics
        val cx = dm.widthPixels / 2f
        val cy = dm.heightPixels / 2f
        val p1 = Path().apply { moveTo(cx, cy) }
        val p2 = Path().apply { moveTo(cx, cy) }
        val s1 = GestureDescription.StrokeDescription(p1, 0L, 40L)
        val s2 = GestureDescription.StrokeDescription(p2, 90L, 40L)
        return dispatchGesture(
            GestureDescription.Builder().addStroke(s1).addStroke(s2).build(),
            null,
            null
        )
    }

    fun startAutoReelSwipe(intervalSec: Long) {
        stopAutoReelSwipe()
        val delayMs = (intervalSec.coerceIn(4L, 120L)) * 1000L
        val r = object : Runnable {
            override fun run() {
                swipeVertical(true)
                handler.postDelayed(this, delayMs)
            }
        }
        autoSwipeRunnable = r
        handler.postDelayed(r, delayMs)
    }

    fun stopAutoReelSwipe() {
        autoSwipeRunnable?.let { handler.removeCallbacks(it) }
        autoSwipeRunnable = null
    }

    fun lockScreenAction(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        } else {
            false
        }
    }

    fun scrollScreen(forward: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val scrollable = findScrollableNode(root)
        if (scrollable != null) {
            val action = if (forward) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            } else {
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            if (scrollable.performAction(action)) return true
        }
        return swipeVertical(forward)
    }

    fun clickByText(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val node = findNodeByTextOrDesc(root, listOf(query.lowercase().trim())) ?: return false
        return clickSelfOrParent(node)
    }

    fun goBackAction(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHomeAction(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun recentsAction(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)

    private fun findScrollableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            val res = findScrollableNode(node.getChild(i))
            if (res != null) return res
        }
        return null
    }

    private fun findNodeByTextOrDesc(
        node: AccessibilityNodeInfo?,
        targets: List<String>
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        val text = node.text?.toString()?.lowercase()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.lowercase()?.trim().orEmpty()
        for (t in targets) {
            if (t.isNotEmpty() && (text.contains(t) || desc.contains(t))) {
                return node
            }
        }
        for (i in 0 until node.childCount) {
            val found = findNodeByTextOrDesc(node.getChild(i), targets)
            if (found != null) return found
        }
        return null
    }

    private fun clickSelfOrParent(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur.isClickable && cur.isEnabled) {
                return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            cur = cur.parent
            depth++
        }
        return false
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        stopAutoReelSwipe()
        instance = null
        super.onDestroy()
    }
}
