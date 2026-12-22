package com.gravityassist.app.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * AccessibilityService giving Jarvis full UI automation capabilities:
 * reading on-screen UI elements, tapping buttons by text or coordinates,
 * typing into inputs, scrolling, and pressing system navigation keys.
 */
class JarvisAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isEnabled.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Active tree is queried on demand via rootInActiveWindow
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        _isEnabled.value = false
        super.onDestroy()
    }

    fun readScreenElements(maxNodes: Int = 80): JSONObject {
        val root = rootInActiveWindow ?: return JSONObject()
            .put("ok", false)
            .put("error", "No active window available to inspect.")

        val elements = JSONArray()
        val pkg = root.packageName?.toString().orEmpty()
        collectInteractiveNodes(root, elements, maxNodes)

        return JSONObject()
            .put("ok", true)
            .put("package", pkg)
            .put("count", elements.length())
            .put("elements", elements)
    }

    fun tapByTextOrCoords(targetText: String?, x: Float?, y: Float?): Pair<Boolean, String> {
        if (!targetText.isNullOrBlank()) {
            val root = rootInActiveWindow
            if (root != null) {
                val node = findNodeByText(root, targetText.trim())
                if (node != null) {
                    // Try semantic accessibility click first (walks up to clickable parent)
                    var clickable: AccessibilityNodeInfo? = node
                    while (clickable != null && !clickable.isClickable) {
                        clickable = clickable.parent
                    }
                    if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return true to "Tapped \"$targetText\""
                    }
                    // Fallback to tapping the center of the node's screen bounds
                    val rect = Rect()
                    node.getBoundsInScreen(rect)
                    if (!rect.isEmpty) {
                        val dispatched = dispatchTapGesture(rect.exactCenterX(), rect.exactCenterY())
                        if (dispatched) return true to "Tapped \"$targetText\" at (${rect.centerX()}, ${rect.centerY()})"
                    }
                }
            }
            if (x == null || y == null) {
                return false to "Could not find UI element matching \"$targetText\". Call read_screen_ui first to see visible labels and coordinates."
            }
        }

        if (x != null && y != null) {
            val ok = dispatchTapGesture(x, y)
            return if (ok) {
                true to "Tapped screen at (${x.toInt()}, ${y.toInt()})"
            } else {
                false to "Failed to dispatch tap gesture at (${x.toInt()}, ${y.toInt()})."
            }
        }

        return false to "Provide either target_text or (x, y) coordinates to tap."
    }

    fun typeIntoField(text: String, fieldHint: String?): Pair<Boolean, String> {
        val root = rootInActiveWindow ?: return false to "No active window available."

        val targetNode: AccessibilityNodeInfo? = when {
            !fieldHint.isNullOrBlank() -> findEditableNode(root, fieldHint.trim())
            else -> root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: findEditableNode(root, null)
        }

        if (targetNode == null) {
            return false to "Could not find an editable text field on screen."
        }

        targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return if (ok) {
            true to "Typed text into screen field"
        } else {
            false to "Found input field, but the app rejected ACTION_SET_TEXT."
        }
    }

    fun scrollScreen(direction: String): Pair<Boolean, String> {
        val metrics = resources.displayMetrics
        val cx = metrics.widthPixels * 0.5f
        val cy = metrics.heightPixels * 0.5f
        val dx = metrics.widthPixels * 0.35f
        val dy = metrics.heightPixels * 0.32f

        val (startX, startY, endX, endY) = when (direction.lowercase()) {
            "down" -> listOf(cx, cy + dy, cx, cy - dy)
            "up" -> listOf(cx, cy - dy, cx, cy + dy)
            "left" -> listOf(cx + dx, cy, cx - dx, cy)
            "right" -> listOf(cx - dx, cy, cx + dx, cy)
            else -> return false to "Invalid scroll direction '$direction'. Use 'down', 'up', 'left', or 'right'."
        }

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 280L))
            .build()

        val ok = dispatchGesture(gesture, null, null)
        return if (ok) {
            true to "Scrolled $direction"
        } else {
            false to "Failed to perform scroll gesture."
        }
    }

    fun pressSystemAction(actionName: String): Pair<Boolean, String> {
        val globalAction = when (actionName.lowercase()) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents", "overview" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "screenshot" -> GLOBAL_ACTION_TAKE_SCREENSHOT
            else -> return false to "Unknown system action '$actionName'. Use back, home, recents, notifications, quick_settings, or screenshot."
        }
        val ok = performGlobalAction(globalAction)
        return if (ok) {
            true to "Pressed $actionName"
        } else {
            false to "System rejected action '$actionName'."
        }
    }

    private fun dispatchTapGesture(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 65L))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun collectInteractiveNodes(
        node: AccessibilityNodeInfo,
        out: JSONArray,
        maxNodes: Int
    ) {
        if (out.length() >= maxNodes) return

        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val hint = node.hintText?.toString()?.trim().orEmpty()
        val interesting = node.isClickable || node.isEditable || node.isCheckable ||
            text.isNotBlank() || desc.isNotBlank()

        if (interesting && node.isVisibleToUser) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (!rect.isEmpty) {
                val obj = JSONObject()
                    .put("center_x", rect.centerX())
                    .put("center_y", rect.centerY())
                    .put("clickable", node.isClickable)
                    .put("editable", node.isEditable)
                if (text.isNotBlank()) obj.put("text", text.take(80))
                if (desc.isNotBlank()) obj.put("desc", desc.take(80))
                if (hint.isNotBlank()) obj.put("hint", hint.take(60))
                out.put(obj)
            }
        }

        for (i in 0 until node.childCount) {
            if (out.length() >= maxNodes) break
            val child = node.getChild(i) ?: continue
            collectInteractiveNodes(child, out, maxNodes)
        }
    }

    private fun findNodeByText(root: AccessibilityNodeInfo, query: String): AccessibilityNodeInfo? {
        val lower = query.lowercase()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var partialMatch: AccessibilityNodeInfo? = null

        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isVisibleToUser) {
                val text = node.text?.toString()?.trim().orEmpty().lowercase()
                val desc = node.contentDescription?.toString()?.trim().orEmpty().lowercase()
                if (text == lower || desc == lower) {
                    return node
                }
                if (partialMatch == null && (text.contains(lower) || desc.contains(lower))) {
                    partialMatch = node
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return partialMatch
    }

    private fun findEditableNode(root: AccessibilityNodeInfo, hintQuery: String?): AccessibilityNodeInfo? {
        val lower = hintQuery?.lowercase()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var fallbackEditable: AccessibilityNodeInfo? = null

        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isVisibleToUser && node.isEditable) {
                if (lower == null) return node
                val combined = listOfNotNull(
                    node.hintText?.toString(),
                    node.text?.toString(),
                    node.contentDescription?.toString()
                ).joinToString(" ").lowercase()
                if (combined.contains(lower)) return node
                if (fallbackEditable == null) fallbackEditable = node
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return fallbackEditable
    }

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set

        private val _isEnabled = MutableStateFlow(false)
        val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()
    }
}
