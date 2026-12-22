package com.gravityassist.app.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import com.gravityassist.app.GravityAssistApp
import com.gravityassist.app.live.LiveBubble
import com.gravityassist.app.screen.ScreenElement
import com.gravityassist.app.screen.ScreenText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Jarvis's eyes and hands. Reads whichever app the user is in (never Jarvis's own windows),
 * numbers what it finds, and taps, types and scrolls with real confirmation from Android.
 */
class JarvisAccessibilityService : AccessibilityService() {

    /** The screen as last read, with the live nodes behind each number. */
    class Snapshot(val text: ScreenText, val nodes: Map<Int, AccessibilityNodeInfo>)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var bubble: LiveBubble? = null

    @Volatile
    private var lastChangeMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isEnabled.value = true
        val session = (application as GravityAssistApp).liveSession
        val newBubble = LiveBubble(this, session)
        bubble = newBubble
        scope.launch { session.showBubble.collect { show -> if (show) newBubble.show() else newBubble.hide() } }
        scope.launch { session.uiState.collect { newBubble.render(it) } }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event != null && event.packageName != packageName) {
            lastChangeMs = SystemClock.uptimeMillis()
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        _isEnabled.value = false
        scope.cancel()
        bubble?.hide()
        bubble = null
        super.onDestroy()
    }

    // Seeing

    /** Reads the app in front, or null if only Jarvis (or nothing readable) is showing. */
    fun capture(): Snapshot? {
        val roots = targetRoots()
        if (roots.isEmpty()) return null
        val screen = screenBounds()
        val elements = mutableListOf<ScreenElement>()
        val nodes = mutableMapOf<Int, AccessibilityNodeInfo>()
        roots.forEach { collect(it, screen, false, 0, elements, nodes) }
        return Snapshot(
            ScreenText(roots.first().packageName?.toString().orEmpty(), elements, elements.size >= MAX_ELEMENTS),
            nodes
        )
    }

    private fun targetRoots(): List<AccessibilityNodeInfo> {
        val candidates = windows
            .filter {
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION ||
                    (it.type == AccessibilityWindowInfo.TYPE_SYSTEM && (it.isActive || it.isFocused))
            }
            .mapNotNull { w -> w.root?.let { w to it } }
            .filter { (_, root) -> root.packageName != packageName }
            .sortedByDescending { (w, _) -> w.layer }
        val main = candidates.firstOrNull { (w, _) -> w.isFocused } ?: candidates.firstOrNull() ?: return emptyList()

        // Add other apps only in split screen. Anything overlapping the main window is hidden behind it.
        val mainBounds = Rect().also(main.first::getBoundsInScreen)
        val besides = candidates.filter { (w, _) ->
            w != main.first && !Rect.intersects(Rect().also(w::getBoundsInScreen), mainBounds)
        }
        return listOf(main.second) + besides.map { it.second }
    }

    private fun collect(
        node: AccessibilityNodeInfo,
        screen: Rect,
        labelledByParent: Boolean,
        depth: Int,
        elements: MutableList<ScreenElement>,
        nodes: MutableMap<Int, AccessibilityNodeInfo>
    ) {
        if (elements.size >= MAX_ELEMENTS || depth > MAX_DEPTH || !node.isVisibleToUser) return

        val actionable = isActionable(node)
        val own = ownLabel(node)
        // A row like "Mother / See you at 6" is one button, not a button plus two loose texts.
        // A whole tappable page has too much text for one label, so its contents are listed one by one.
        val merged = if (actionable && own.isEmpty()) childText(node) else null
        val label = if (actionable && own.isEmpty()) merged.orEmpty().ifEmpty { idLabel(node) } else own

        if (actionable || (own.isNotEmpty() && !labelledByParent)) {
            val bounds = Rect().also(node::getBoundsInScreen)
            if (bounds.intersect(screen) && !bounds.isEmpty) {
                val id = elements.size + 1
                elements.add(
                    ScreenElement(
                        id, kindOf(node), label.take(MAX_LABEL),
                        bounds.left, bounds.top, bounds.right, bounds.bottom, stateOf(node)
                    )
                )
                nodes[id] = node
            }
        }

        val childrenLabelled = if (actionable) merged != null else labelledByParent
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collect(it, screen, childrenLabelled, depth + 1, elements, nodes) }
        }
    }

    private fun isActionable(node: AccessibilityNodeInfo) =
        node.isClickable || node.isLongClickable || node.isEditable || node.isCheckable

    private fun ownLabel(node: AccessibilityNodeInfo): String {
        if (node.isPassword) return "password"
        return listOf(node.text, node.contentDescription, node.hintText)
            .firstOrNull { !it.isNullOrBlank() }
            ?.toString()?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
    }

    /** The text inside a button or row, or null if there is too much of it to be a label. */
    private fun childText(node: AccessibilityNodeInfo): String? {
        val parts = mutableListOf<String>()
        fun visit(n: AccessibilityNodeInfo, depth: Int) {
            for (i in 0 until n.childCount) {
                if (parts.size > 5 || depth > 12) return
                val child = n.getChild(i) ?: continue
                if (!child.isVisibleToUser || isActionable(child)) continue
                ownLabel(child).takeIf { it.isNotEmpty() }?.let(parts::add)
                visit(child, depth + 1)
            }
        }
        visit(node, 0)
        return parts.joinToString(" / ").takeIf { parts.size <= 5 && it.length <= MAX_LABEL }
    }

    /** Icon buttons often have no text, but their internal name ("btn_send") says what they do. */
    private fun idLabel(node: AccessibilityNodeInfo): String =
        node.viewIdResourceName?.substringAfterLast('/')?.replace('_', ' ')?.trim().orEmpty()

    private fun kindOf(node: AccessibilityNodeInfo): String {
        val cls = node.className?.toString().orEmpty()
        return when {
            node.isEditable -> "input"
            node.isCheckable -> if (cls.endsWith("Switch")) "switch" else "checkbox"
            node.isClickable || node.isLongClickable -> "button"
            else -> "text"
        }
    }

    private fun stateOf(node: AccessibilityNodeInfo): List<String> = buildList {
        if (node.isCheckable) add(if (node.isChecked) "on" else "off")
        if (node.isSelected) add("selected")
        if (node.isFocused && node.isEditable) add("focused")
        if (!node.isEnabled) add("disabled")
    }

    /** Waits for the app to stop redrawing, so Jarvis doesn't read a half-loaded screen. */
    suspend fun awaitSettled(maxWaitMs: Long = 2_500L) {
        delay(300L)
        withTimeoutOrNull(maxWaitMs) {
            while (SystemClock.uptimeMillis() - lastChangeMs < QUIET_MS) delay(60L)
        }
    }

    /** A picture of the screen for apps with no readable elements. Needs Android 11. */
    suspend fun takePicture(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return withTimeoutOrNull(4_000L) { captureBitmap() }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun captureBitmap(): Bitmap? =
        suspendCancellableCoroutine { cont ->
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val buffer = screenshot.hardwareBuffer
                    val copy = runCatching {
                        Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                            ?.copy(Bitmap.Config.ARGB_8888, false)
                    }.getOrNull()
                    buffer.close()
                    if (cont.isActive) cont.resume(copy)
                }

                override fun onFailure(errorCode: Int) {
                    if (cont.isActive) cont.resume(null)
                }
            })
        }

    // Acting

    /** Presses the element itself when the app allows it, otherwise touches the middle of it. */
    suspend fun press(node: AccessibilityNodeInfo, element: ScreenElement, long: Boolean): Boolean {
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var target: AccessibilityNodeInfo? = node
        while (target != null && !(if (long) target.isLongClickable else target.isClickable)) target = target.parent
        if (target != null && target.performAction(action)) return true
        return touch(element.centerX.toFloat(), element.centerY.toFloat(), long)
    }

    suspend fun touch(x: Float, y: Float, long: Boolean): Boolean =
        gesture(Path().apply { moveTo(x, y) }, if (long) 700L else 65L)

    suspend fun swipe(direction: String): Boolean {
        val b = screenBounds()
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        val dx = b.width() * 0.35f
        val dy = b.height() * 0.28f
        val path = Path()
        when (direction) {
            "down" -> { path.moveTo(cx, cy + dy); path.lineTo(cx, cy - dy) }
            "up" -> { path.moveTo(cx, cy - dy); path.lineTo(cx, cy + dy) }
            "left" -> { path.moveTo(cx + dx, cy); path.lineTo(cx - dx, cy) }
            "right" -> { path.moveTo(cx - dx, cy); path.lineTo(cx + dx, cy) }
            else -> return false
        }
        return gesture(path, 350L)
    }

    private suspend fun gesture(path: Path, durationMs: Long): Boolean {
        val description = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()
        // Let the touch pass through the bubble, or Jarvis could press its own Stop button.
        return try {
            withContext(Dispatchers.Main) { bubble?.setTouchable(false) }
            delay(80L)
            withTimeoutOrNull(durationMs + 3_000L) {
                suspendCancellableCoroutine { cont ->
                    val callback = object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    }
                    if (!dispatchGesture(description, callback, null) && cont.isActive) cont.resume(false)
                }
            } ?: false
        } finally {
            scope.launch { bubble?.setTouchable(true) }
        }
    }

    fun focusedInput(): AccessibilityNodeInfo? =
        targetRoots().firstNotNullOfOrNull { it.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }?.takeIf { it.isEditable }

    fun setText(node: AccessibilityNodeInfo, text: String): Boolean {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        })
    }

    /** Presses the keyboard's Enter / Search / Go key. Needs Android 11. */
    fun pressEnter(node: AccessibilityNodeInfo): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)

    fun systemAction(name: String): Boolean {
        val action = when (name) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents", "overview" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "screenshot" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_TAKE_SCREENSHOT else return false
            else -> return false
        }
        return performGlobalAction(action)
    }

    fun screenBounds(): Rect {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        }
        val size = android.graphics.Point()
        @Suppress("DEPRECATION")
        getSystemService(WindowManager::class.java).defaultDisplay.getRealSize(size)
        return Rect(0, 0, size.x, size.y)
    }

    companion object {
        private const val MAX_ELEMENTS = 120
        private const val MAX_DEPTH = 60
        private const val MAX_LABEL = 120
        private const val QUIET_MS = 350L

        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set

        private val _isEnabled = MutableStateFlow(false)
        val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()
    }
}
