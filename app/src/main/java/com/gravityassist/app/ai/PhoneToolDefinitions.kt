package com.gravityassist.app.ai

import com.gravityassist.app.data.McpServerConfig
import org.json.JSONArray
import org.json.JSONObject

/**
 * Function tool and Remote MCP Server declarations formatted for the Gemini Interactions API.
 */
object PhoneToolDefinitions {

    fun buildToolsArray(
        includeAntigravityCodeExecution: Boolean = false,
        mcpServers: List<McpServerConfig> = emptyList()
    ): JSONArray {
        val tools = JSONArray()
        if (includeAntigravityCodeExecution) {
            tools.put(JSONObject().put("type", "code_execution"))
        }

        mcpServers
            .filter { it.enabled && it.url.isNotBlank() }
            .forEach { server ->
                val mcpObj = JSONObject()
                    .put("type", "mcp_server")
                    .put("name", server.normalizedName())
                    .put("url", server.url.trim())
                if (server.authHeader.isNotBlank()) {
                    mcpObj.put("headers", JSONObject().put("Authorization", server.authHeader.trim()))
                }
                tools.put(mcpObj)
            }

        allFunctionTools().forEach { tools.put(it) }
        return tools
    }

    /**
     * Formats all phone tools for Gemini 4 Live (`BidiGenerateContent` `tools[].functionDeclarations`).
     * BLOCKING makes the model wait for each result. Its default is to carry on without it, which
     * breaks multi-step screen control. BLOCKING is only allowed while `thinking_level` is unset.
     */
    fun buildLiveFunctionDeclarations(): JSONArray {
        val declarations = JSONArray()
        allFunctionTools().forEach { fn ->
            val decl = JSONObject()
                .put("name", fn.getString("name"))
                .put("description", fn.getString("description"))
                .put("parameters", fn.getJSONObject("parameters"))
                .put("behavior", "BLOCKING")
            declarations.put(decl)
        }
        return declarations
    }

    private fun allFunctionTools(): List<JSONObject> = listOf(
        functionTool(
            name = "maps_navigate",
            description = "Start turn-by-turn navigation or show directions in Google Maps to a destination.",
            properties = mapOf(
                "destination" to prop("string", "Destination address, business name, or place (e.g., 'Golden Gate Bridge' or 'nearest Trader Joe\\'s')."),
                "mode" to prop("string", "Travel mode: 'driving', 'walking', 'bicycling', or 'transit'. Default is 'driving'."),
                "start_navigation" to prop("boolean", "If true, start turn-by-turn navigation immediately. If false, open the route overview/directions screen.")
            ),
            required = listOf("destination")
        ),
        functionTool(
            name = "maps_search",
            description = "Search for places, businesses, or landmarks on Google Maps (e.g., coffee shops, gas stations, restaurants).",
            properties = mapOf(
                "query" to prop("string", "Search query for Google Maps (e.g., 'ramen near me', 'EV charger').")
            ),
            required = listOf("query")
        ),
        functionTool(
            name = "set_alarm",
            description = "Set an alarm on the user's phone.",
            properties = mapOf(
                "hour" to prop("integer", "Hour in 24-hour format (0-23)."),
                "minute" to prop("integer", "Minute (0-59)."),
                "message" to prop("string", "Optional label for the alarm."),
                "skip_ui" to prop("boolean", "If true, set the alarm silently without opening the Clock UI. Default true.")
            ),
            required = listOf("hour", "minute")
        ),
        functionTool(
            name = "set_timer",
            description = "Start a countdown timer on the user's phone.",
            properties = mapOf(
                "seconds" to prop("integer", "Duration of the timer in seconds."),
                "message" to prop("string", "Optional label for the timer."),
                "skip_ui" to prop("boolean", "If true, start the timer immediately without showing setup UI. Default true.")
            ),
            required = listOf("seconds")
        ),
        functionTool(
            name = "create_calendar_event",
            description = "Open the Calendar app pre-filled to create a new event or reminder.",
            properties = mapOf(
                "title" to prop("string", "Title of the calendar event."),
                "description" to prop("string", "Optional notes or details."),
                "location" to prop("string", "Optional event location."),
                "start_time_iso" to prop("string", "Optional start time in ISO-8601 local format YYYY-MM-DDTHH:MM (e.g., '2026-12-22T14:30')."),
                "duration_minutes" to prop("integer", "Optional duration in minutes (default 60)."),
                "all_day" to prop("boolean", "Whether this is an all-day event.")
            ),
            required = listOf("title")
        ),
        functionTool(
            name = "make_phone_call",
            description = "Call someone. Give either the contact as the user said it (e.g. 'mom') or a phone number.",
            properties = mapOf(
                "contact" to prop("string", "Who to call, in the user's own words (e.g. 'mom', 'Dr. Patel')."),
                "phone_number" to prop("string", "Phone number, only if the user gave one."),
                "place_immediately" to prop("boolean", "If true and CALL_PHONE permission is granted, place the call immediately; otherwise open the dialer pre-filled. Default false.")
            ),
            required = emptyList()
        ),
        functionTool(
            name = "draft_sms",
            description = "Open the messaging app with a text ready to send. Give either the contact as the user said it or a phone number.",
            properties = mapOf(
                "contact" to prop("string", "Who to text, in the user's own words (e.g. 'mom')."),
                "phone_number" to prop("string", "Phone number, only if the user gave one."),
                "message" to prop("string", "Text message body to pre-fill.")
            ),
            required = listOf("message")
        ),
        functionTool(
            name = "draft_email",
            description = "Open the user's email app with a pre-filled recipient, subject, and body.",
            properties = mapOf(
                "to" to prop("string", "Recipient email address."),
                "subject" to prop("string", "Email subject line."),
                "body" to prop("string", "Email body text.")
            ),
            required = listOf("to")
        ),
        functionTool(
            name = "open_app",
            description = "Open an installed Android app by its name or package ID (e.g., 'Spotify', 'YouTube', 'Camera', 'Gmail').",
            properties = mapOf(
                "app_name" to prop("string", "Display name or package name of the app to open.")
            ),
            required = listOf("app_name")
        ),
        functionTool(
            name = "list_installed_apps",
            description = "List launchable apps installed on the phone, optionally filtered by a search keyword.",
            properties = mapOf(
                "filter" to prop("string", "Optional substring to filter app names or package IDs.")
            ),
            required = emptyList()
        ),
        functionTool(
            name = "open_url",
            description = "Open a web URL or deep link in the default browser or handling app.",
            properties = mapOf(
                "url" to prop("string", "Full URL including scheme (e.g., 'https://...').")
            ),
            required = listOf("url")
        ),
        functionTool(
            name = "web_search",
            description = "Launch a web search on the user's phone.",
            properties = mapOf(
                "query" to prop("string", "Search query.")
            ),
            required = listOf("query")
        ),
        functionTool(
            name = "play_media",
            description = "Ask the phone's media player (e.g., Spotify, YouTube Music) to search for and play a song, artist, playlist, or podcast.",
            properties = mapOf(
                "query" to prop("string", "What to play (song title, artist, album, or playlist).")
            ),
            required = listOf("query")
        ),
        functionTool(
            name = "open_settings",
            description = "Open a specific Android Settings page.",
            properties = mapOf(
                "section" to prop(
                    "string",
                    "Settings section: 'main', 'wifi', 'bluetooth', 'display', 'sound', 'battery', 'location', 'apps', 'assistant', 'airplane'."
                )
            ),
            required = listOf("section")
        ),
        functionTool(
            name = "set_clipboard",
            description = "Copy text to the phone's clipboard so the user can paste it anywhere.",
            properties = mapOf(
                "text" to prop("string", "Text to copy to clipboard."),
                "label" to prop("string", "Optional short label for the clipboard item.")
            ),
            required = listOf("text")
        ),
        functionTool(
            name = "get_device_context",
            description = "Get the phone's current local date, time, timezone, battery level, charging state, and network connectivity.",
            properties = emptyMap(),
            required = emptyList()
        ),
        functionTool(
            name = "launch_android_intent",
            description = "Power-user tool to launch any Android Intent (action, data URI, package, MIME type, string extras) for tasks not covered by dedicated tools.",
            properties = mapOf(
                "action" to prop("string", "Android Intent action string (e.g., 'android.intent.action.VIEW', 'android.media.action.IMAGE_CAPTURE')."),
                "data_uri" to prop("string", "Optional URI string for Intent.setData()."),
                "package_name" to prop("string", "Optional target package name to restrict the Intent."),
                "mime_type" to prop("string", "Optional MIME type (e.g., 'text/plain')."),
                "string_extras" to prop("object", "Optional key-value map of string extras to attach to the Intent.")
            ),
            required = listOf("action")
        ),
        functionTool(
            name = "read_screen_ui",
            description = "List what is on screen in the app in front: numbered buttons, inputs and text.",
            properties = emptyMap(),
            required = emptyList()
        ),
        functionTool(
            name = "look_at_screen",
            description = "Take a picture of the screen. Use when read_screen_ui is missing what you need, such as games, maps, photos or unlabelled icons. Live voice mode only.",
            properties = emptyMap(),
            required = emptyList()
        ),
        functionTool(
            name = "tap_screen",
            description = "Tap something and get the updated screen back. Prefer element. Use x and y only for things not in the list.",
            properties = mapOf(
                "element" to prop("integer", "Element number from the newest screen list."),
                "target_text" to prop("string", "Visible text of the thing to tap, if you have no element number."),
                "x" to prop("integer", "Horizontal position from 0 (left) to 1000 (right). Not pixels."),
                "y" to prop("integer", "Vertical position from 0 (top) to 1000 (bottom). Not pixels."),
                "description" to prop("string", "What you are tapping. Required with x and y."),
                "long_press" to prop("boolean", "Press and hold instead of tapping."),
                "user_confirmed" to prop("boolean", "True only after the user said yes to this exact action.")
            ),
            required = emptyList()
        ),
        functionTool(
            name = "type_into_screen",
            description = "Replace the contents of a text box and get the updated screen back. Without element, uses the active text box.",
            properties = mapOf(
                "text" to prop("string", "The text to type."),
                "element" to prop("integer", "Element number of the input from the newest screen list."),
                "target_text" to prop("string", "Label or hint of the input, if you have no element number."),
                "submit" to prop("boolean", "Press Enter or Search on the keyboard afterwards."),
                "user_confirmed" to prop("boolean", "True only after the user said yes to this exact action.")
            ),
            required = listOf("text")
        ),
        functionTool(
            name = "scroll_screen",
            description = "Scroll or swipe and get the updated screen back.",
            properties = mapOf(
                "direction" to prop("string", "'down' shows what is further down the page. Also 'up', 'left' (next page) or 'right'.")
            ),
            required = listOf("direction")
        ),
        functionTool(
            name = "press_system_action",
            description = "Press an Android system button and get the updated screen back.",
            properties = mapOf(
                "action" to prop("string", "One of: 'back', 'home', 'recents', 'notifications', 'quick_settings', 'screenshot'.")
            ),
            required = listOf("action")
        ),
        functionTool(
            name = "find_contact",
            description = "Look up someone in the user's contacts by whatever the user calls them (e.g. 'mom').",
            properties = mapOf("name" to prop("string", "The name in the user's own words.")),
            required = listOf("name")
        ),
        functionTool(
            name = "remember_contact",
            description = "Remember who the user means by a name, for good. Use after they tell you, e.g. alias 'mom' for contact 'Mother'.",
            properties = mapOf(
                "alias" to prop("string", "What the user calls them."),
                "contact_name" to prop("string", "The full name exactly as saved in contacts.")
            ),
            required = listOf("alias", "contact_name")
        ),
        functionTool(
            name = "remember",
            description = "Save a lasting fact about the user so you know it in every future conversation.",
            properties = mapOf("fact" to prop("string", "One self-contained sentence, e.g. 'Prefers Spotify for music.'")),
            required = listOf("fact")
        ),
        functionTool(
            name = "forget",
            description = "Delete something you remember. Give the memory_id of a fact, or the alias of a person.",
            properties = mapOf(
                "memory_id" to prop("integer", "Number in brackets next to the memory."),
                "alias" to prop("string", "What the user calls a person, to forget who it refers to.")
            ),
            required = emptyList()
        ),
        functionTool(
            name = "search_memory",
            description = "Search saved memories and all past conversations with the user.",
            properties = mapOf("query" to prop("string", "Key words to look for.")),
            required = listOf("query")
        )
    )

    private fun prop(type: String, description: String): JSONObject =
        JSONObject()
            .put("type", type)
            .put("description", description)

    private fun functionTool(
        name: String,
        description: String,
        properties: Map<String, JSONObject>,
        required: List<String>
    ): JSONObject {
        val propsObj = JSONObject()
        properties.forEach { (k, v) -> propsObj.put(k, v) }

        val reqArray = JSONArray()
        required.forEach { reqArray.put(it) }

        val parameters = JSONObject()
            .put("type", "object")
            .put("properties", propsObj)
            .put("required", reqArray)

        return JSONObject()
            .put("type", "function")
            .put("name", name)
            .put("description", description)
            .put("parameters", parameters)
    }
}
