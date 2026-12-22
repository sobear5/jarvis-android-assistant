package com.gravityassist.app.screen

import com.gravityassist.app.assistant.JarvisAccessibilityService
import com.gravityassist.app.live.AssistScreenBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Runs the screen tools as look, act, check: every action waits for the app to settle and
 * reports the new screen, so the model always works from what is really there.
 */
class ScreenController(
    private val riskGate: RiskGate,
    private val clearTheWay: suspend () -> Unit
) {
    class Outcome(val success: Boolean, val summary: String, val payload: JSONObject)

    private val mutex = Mutex()
    private var last: JarvisAccessibilityService.Snapshot? = null

    suspend fun run(tool: String, args: JSONObject): Outcome = mutex.withLock {
        val service = JarvisAccessibilityService.instance ?: return@withLock fail(
            "Screen control is off. Ask the user to open Jarvis, then Settings, then Enable Screen Touch Control. " +
                "If Android says the setting is restricted, they open Jarvis's App info, tap the three dots, and choose Allow restricted settings."
        )
        clearTheWay()
        withContext(Dispatchers.Default) {
            when (tool) {
                "read_screen_ui" -> read(service)
                "look_at_screen" -> look(service)
                "tap_screen" -> tap(service, args)
                "type_into_screen" -> type(service, args)
                "scroll_screen" -> {
                    val direction = args.optString("direction", "down").lowercase()
                    if (direction !in setOf("up", "down", "left", "right")) {
                        fail("Direction must be up, down, left or right.")
                    } else {
                        act(service, "Scrolled $direction") { service.swipe(direction) }
                    }
                }
                "press_system_action" -> {
                    val action = args.optString("action", "back").lowercase()
                    act(service, "Pressed $action") { service.systemAction(action) }
                }
                else -> fail("Unknown screen tool: $tool")
            }
        }
    }

    private suspend fun read(service: JarvisAccessibilityService): Outcome {
        service.awaitSettled(1_500L)
        val snapshot = service.capture().also { last = it } ?: return fail(NOTHING_IN_FRONT)
        return Outcome(true, "Read the screen", describe(snapshot).put("ok", true))
    }

    private suspend fun look(service: JarvisAccessibilityService): Outcome {
        if (!AssistScreenBridge.hasLiveFrameListener) {
            return fail("Pictures only work in live voice mode. Use read_screen_ui instead.")
        }
        service.awaitSettled(1_500L)
        val picture = service.takePicture()
            ?: return fail("Couldn't take a picture. The app may block screenshots, or this phone is older than Android 11.")
        val jpeg = AssistScreenBridge.encodeBitmapToJpeg(picture)
        picture.recycle()
        AssistScreenBridge.dispatchLiveFrame(jpeg)
        return Outcome(
            true, "Looked at the screen",
            JSONObject().put("ok", true).put("note", "A picture of the current screen was just sent to you. Tap with x and y from 0 to 1000.")
        )
    }

    private suspend fun tap(service: JarvisAccessibilityService, args: JSONObject): Outcome {
        val confirmed = args.optBoolean("user_confirmed", false)
        val long = args.optBoolean("long_press", false)

        if (args.has("element") || args.optString("target_text").isNotBlank()) {
            val target = findTarget(service, args) ?: return missing(service, args)
            val (element, node) = target
            // Tapping into a text box is harmless even if its hint says "Send a message".
            if (element.kind != "input" && !riskGate.allow(element.label, confirmed)) return needsConfirmation(element.label)
            return act(service, "Tapped ${element.label.ifEmpty { "item ${element.id}" }}") { service.press(node, element, long) }
        }

        if (!args.has("x") || !args.has("y")) return fail("Give an element number, target_text, or x and y.")
        val nx = args.optDouble("x")
        val ny = args.optDouble("y")
        if (nx.isNaN() || ny.isNaN() || nx !in 0.0..1000.0 || ny !in 0.0..1000.0) {
            return fail("x and y must be between 0 and 1000, as a share of the screen width and height.")
        }
        val bounds = service.screenBounds()
        val x = (bounds.left + nx / 1000.0 * (bounds.width() - 1)).toFloat()
        val y = (bounds.top + ny / 1000.0 * (bounds.height() - 1)).toFloat()
        val under = service.capture()?.text?.elements?.let { ScreenElement.smallestAt(it, x, y) }
        val said = args.optString("description").trim()
        if (said.isEmpty() && under?.label.isNullOrEmpty()) {
            return fail("Say what you are tapping in the description field.")
        }
        val risky = listOf(under?.takeIf { it.kind != "input" }?.label.orEmpty(), said).firstOrNull(RiskGate::isRisky)
        if (risky != null && !riskGate.allow(risky, confirmed)) return needsConfirmation(risky)
        return act(service, "Tapped ${said.ifEmpty { under?.label.orEmpty() }}") { service.touch(x, y, long) }
    }

    private suspend fun type(service: JarvisAccessibilityService, args: JSONObject): Outcome {
        val text = args.optString("text")
        val submit = args.optBoolean("submit", false)
        val named = args.has("element") || args.optString("target_text").isNotBlank()
        var field = if (named) {
            (findTarget(service, args) ?: return missing(service, args)).let { (element, node) ->
                if (node.isEditable) node else {
                    // Search bars are often a button that opens the real text box.
                    if (!riskGate.allow(element.label, false)) return needsConfirmation(element.label)
                    service.press(node, element, false)
                    service.awaitSettled()
                    service.focusedInput()
                }
            }
        } else {
            service.focusedInput()
                ?: service.capture()?.let { s -> s.nodes.values.filter { it.isEditable }.singleOrNull() }
        } ?: return fail("No text box is active. Read the screen and give the element number of the input.")

        field.refresh()
        if (field.isPassword) return fail("That is a password box. Ask the user to type it themselves.")

        val label = listOf(field.hintText, field.contentDescription, field.viewIdResourceName)
            .joinToString(" ") { it?.toString().orEmpty() }
        if (submit && !Regex("search|url|address bar|find", RegexOption.IGNORE_CASE).containsMatchIn(label) &&
            !riskGate.allow("Send \"${text.take(200)}\"", args.optBoolean("user_confirmed", false))
        ) {
            return needsConfirmation("Send \"${text.take(200)}\"")
        }

        return act(service, if (submit) "Typed and submitted text" else "Typed text") {
            if (!service.setText(field, text)) {
                // Some apps swap the box for a new one once it is focused.
                service.awaitSettled(800L)
                field = service.focusedInput() ?: return@act false
                if (field.isPassword || !service.setText(field, text)) return@act false
            }
            !submit || service.pressEnter(field)
        }
    }

    private suspend fun act(
        service: JarvisAccessibilityService,
        summary: String,
        action: suspend () -> Boolean
    ): Outcome {
        val before = service.capture()?.text?.signature()
        val accepted = action()
        service.awaitSettled()
        val after = service.capture().also { last = it }
        val payload = after?.let(::describe) ?: JSONObject().put("screen", "($NOTHING_IN_FRONT)")
        payload.put("ok", accepted).put("screen_changed", after?.text?.signature() != before)
        if (!accepted) payload.put("error", "Android did not accept that action.")
        return Outcome(accepted, if (accepted) summary else "Couldn't do that: $summary", payload)
    }

    private fun findTarget(
        service: JarvisAccessibilityService,
        args: JSONObject
    ): Pair<ScreenElement, android.view.accessibility.AccessibilityNodeInfo>? {
        if (args.has("element")) {
            val id = args.optInt("element", -1)
            val snapshot = last ?: return null
            val element = snapshot.text.elements.firstOrNull { it.id == id } ?: return null
            val node = snapshot.nodes[id] ?: return null
            // refresh() is false once the element has left the screen, so a stale number is never tapped.
            if (!node.refresh() || !node.isVisibleToUser) return null
            val now = android.graphics.Rect().also(node::getBoundsInScreen)
            return element.copy(left = now.left, top = now.top, right = now.right, bottom = now.bottom) to node
        }
        val snapshot = service.capture().also { last = it } ?: return null
        val element = snapshot.text.findByText(args.optString("target_text")) ?: return null
        return snapshot.nodes[element.id]?.let { element to it }
    }

    /** The target is gone, so hand back what is there now instead of just an error. */
    private fun missing(service: JarvisAccessibilityService, args: JSONObject): Outcome {
        val what = if (args.has("element")) "Element ${args.opt("element")}" else "\"${args.optString("target_text")}\""
        val snapshot = service.capture().also { last = it } ?: return fail(NOTHING_IN_FRONT)
        val error = "$what is not on screen any more. Use the current list."
        return Outcome(false, "$what not found", describe(snapshot).put("ok", false).put("error", error))
    }

    private fun needsConfirmation(label: String) = Outcome(
        false, "Waiting for your OK: $label",
        JSONObject().put("ok", false).put("needs_confirmation", true).put("action", label).put(
            "error",
            "Not done yet. Tell the user exactly what will happen and ask for a yes. After they agree, repeat this call with user_confirmed true."
        )
    )

    private fun describe(snapshot: JarvisAccessibilityService.Snapshot) = JSONObject()
        .put("app", snapshot.text.packageName)
        .put("screen", snapshot.text.render())

    private fun fail(message: String) = Outcome(false, message, JSONObject().put("ok", false).put("error", message))

    companion object {
        val TOOLS = setOf(
            "read_screen_ui", "look_at_screen", "tap_screen", "type_into_screen", "scroll_screen", "press_system_action"
        )
        private const val NOTHING_IN_FRONT = "No other app is open in front of Jarvis. Use open_app first."
    }
}
