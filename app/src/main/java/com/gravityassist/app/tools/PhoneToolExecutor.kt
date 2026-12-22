package com.gravityassist.app.tools

import android.Manifest
import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class ToolExecutionResult(
    val success: Boolean,
    val summary: String,
    val payload: JSONObject
)

/**
 * Executes phone-native actions requested by the Gemini / Antigravity agent.
 */
class PhoneToolExecutor(private val context: Context) {

    suspend fun execute(toolName: String, args: JSONObject): ToolExecutionResult =
        withContext(Dispatchers.Main) {
            try {
                when (toolName) {
                    "maps_navigate" -> mapsNavigate(args)
                    "maps_search" -> mapsSearch(args)
                    "set_alarm" -> setAlarm(args)
                    "set_timer" -> setTimer(args)
                    "create_calendar_event" -> createCalendarEvent(args)
                    "make_phone_call" -> makePhoneCall(args)
                    "draft_sms" -> draftSms(args)
                    "draft_email" -> draftEmail(args)
                    "open_app" -> openApp(args)
                    "list_installed_apps" -> listInstalledApps(args)
                    "open_url" -> openUrl(args)
                    "web_search" -> webSearch(args)
                    "play_media" -> playMedia(args)
                    "open_settings" -> openSettings(args)
                    "set_clipboard" -> setClipboard(args)
                    "get_device_context" -> getDeviceContext()
                    "launch_android_intent" -> launchAndroidIntent(args)
                    "read_screen_ui" -> readScreenUi()
                    "tap_screen" -> tapScreen(args)
                    "type_into_screen" -> typeIntoScreen(args)
                    "scroll_screen" -> scrollScreen(args)
                    "press_system_action" -> pressSystemAction(args)
                    else -> failure("Unknown tool: $toolName")
                }
            } catch (e: Exception) {
                failure("Failed to execute $toolName: ${e.message ?: e::class.java.simpleName}")
            }
        }

    private fun mapsNavigate(args: JSONObject): ToolExecutionResult {
        val destination = args.optString("destination", "").trim()
        if (destination.isBlank()) return failure("Destination is required.")

        val mode = args.optString("mode", "driving").lowercase()
        val startNav = args.optBoolean("start_navigation", true)
        val encodedDest = URLEncoder.encode(destination, "UTF-8")

        val intent = if (startNav && mode != "transit") {
            val modeCode = when (mode) {
                "walking" -> "w"
                "bicycling" -> "b"
                else -> "d"
            }
            Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$encodedDest&mode=$modeCode")).apply {
                setPackage("com.google.android.apps.maps")
            }
        } else {
            val travelMode = when (mode) {
                "walking", "bicycling", "transit", "driving" -> mode
                else -> "driving"
            }
            val dirUrl = "https://www.google.com/maps/dir/?api=1&destination=$encodedDest&travelmode=$travelMode"
            Intent(Intent.ACTION_VIEW, Uri.parse(dirUrl))
        }

        val launched = startActivitySafe(intent) || startActivitySafe(
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$encodedDest")
            )
        )

        return if (launched) {
            val verb = if (startNav && mode != "transit") "Navigating to" else "Opening directions to"
            success("$verb $destination ($mode)", JSONObject().put("destination", destination).put("mode", mode))
        } else {
            failure("No Maps or browser app available to open directions.")
        }
    }

    private fun mapsSearch(args: JSONObject): ToolExecutionResult {
        val query = args.optString("query", "").trim()
        if (query.isBlank()) return failure("Search query is required.")
        val encoded = URLEncoder.encode(query, "UTF-8")

        val mapsIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded")).apply {
            setPackage("com.google.android.apps.maps")
        }
        val launched = startActivitySafe(mapsIntent) ||
            startActivitySafe(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded"))) ||
            startActivitySafe(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=$encoded")))

        return if (launched) {
            success("Searching Maps for \"$query\"", JSONObject().put("query", query))
        } else {
            failure("Could not launch Google Maps search.")
        }
    }

    private fun setAlarm(args: JSONObject): ToolExecutionResult {
        val hour = args.optInt("hour", -1)
        val minute = args.optInt("minute", -1)
        if (hour !in 0..23 || minute !in 0..59) {
            return failure("Invalid alarm time: hour=$hour, minute=$minute")
        }
        val message = args.optString("message", "").trim()
        val skipUi = args.optBoolean("skip_ui", true)

        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
            if (message.isNotBlank()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, message)
            }
        }
        return if (startActivitySafe(intent)) {
            val timeStr = String.format("%02d:%02d", hour, minute)
            success("Alarm set for $timeStr" + if (message.isNotBlank()) " ($message)" else "")
        } else {
            failure("No Clock app found to set alarm.")
        }
    }

    private fun setTimer(args: JSONObject): ToolExecutionResult {
        val seconds = args.optInt("seconds", 0)
        if (seconds <= 0) return failure("Timer duration must be greater than 0 seconds.")
        val message = args.optString("message", "").trim()
        val skipUi = args.optBoolean("skip_ui", true)

        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
            if (message.isNotBlank()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, message)
            }
        }
        return if (startActivitySafe(intent)) {
            success("Timer started for ${formatDuration(seconds)}" + if (message.isNotBlank()) " ($message)" else "")
        } else {
            failure("No Clock app found to set timer.")
        }
    }

    private fun createCalendarEvent(args: JSONObject): ToolExecutionResult {
        val title = args.optString("title", "").trim()
        if (title.isBlank()) return failure("Event title is required.")

        val description = args.optString("description", "").trim()
        val location = args.optString("location", "").trim()
        val startIso = args.optString("start_time_iso", "").trim()
        val durationMin = args.optInt("duration_minutes", 60).coerceAtLeast(1)
        val allDay = args.optBoolean("all_day", false)

        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title)
            if (description.isNotBlank()) putExtra(CalendarContract.Events.DESCRIPTION, description)
            if (location.isNotBlank()) putExtra(CalendarContract.Events.EVENT_LOCATION, location)
            putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)

            if (startIso.isNotBlank()) {
                val startMillis = parseIsoToMillis(startIso)
                if (startMillis != null) {
                    putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
                    putExtra(CalendarContract.EXTRA_EVENT_END_TIME, startMillis + durationMin * 60_000L)
                }
            }
        }

        return if (startActivitySafe(intent)) {
            success("Opened Calendar event: $title")
        } else {
            failure("No Calendar app found on device.")
        }
    }

    private fun makePhoneCall(args: JSONObject): ToolExecutionResult {
        val number = args.optString("phone_number", "").trim()
        if (number.isBlank()) return failure("Phone number is required.")
        val placeImmediately = args.optBoolean("place_immediately", false)

        val hasCallPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        val action = if (placeImmediately && hasCallPermission) {
            Intent.ACTION_CALL
        } else {
            Intent.ACTION_DIAL
        }
        val intent = Intent(action, Uri.parse("tel:${Uri.encode(number)}"))
        return if (startActivitySafe(intent)) {
            val label = if (action == Intent.ACTION_CALL) "Calling $number" else "Opened dialer for $number"
            success(label)
        } else {
            failure("Could not launch phone dialer.")
        }
    }

    private fun draftSms(args: JSONObject): ToolExecutionResult {
        val number = args.optString("phone_number", "").trim()
        val message = args.optString("message", "").trim()
        if (number.isBlank()) return failure("Recipient phone number is required.")

        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(number)}")).apply {
            putExtra("sms_body", message)
        }
        return if (startActivitySafe(intent)) {
            success("Drafted SMS to $number")
        } else {
            failure("No SMS messaging app found.")
        }
    }

    private fun draftEmail(args: JSONObject): ToolExecutionResult {
        val to = args.optString("to", "").trim()
        val subject = args.optString("subject", "").trim()
        val body = args.optString("body", "").trim()
        if (to.isBlank()) return failure("Recipient email address is required.")

        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
            putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
            if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
            if (body.isNotBlank()) putExtra(Intent.EXTRA_TEXT, body)
        }
        return if (startActivitySafe(intent)) {
            success("Drafted email to $to")
        } else {
            failure("No email app found on device.")
        }
    }

    private fun openApp(args: JSONObject): ToolExecutionResult {
        val query = args.optString("app_name", "").trim()
        if (query.isBlank()) return failure("App name is required.")

        val pm = context.packageManager

        // Direct package match first
        pm.getLaunchIntentForPackage(query)?.let { direct ->
            if (startActivitySafe(direct)) {
                return success("Opened $query", JSONObject().put("package", query))
            }
        }

        val apps = queryLaunchableApps()
        val normalized = query.lowercase()
        val match = apps.firstOrNull { it.first.lowercase() == normalized }
            ?: apps.firstOrNull { it.first.lowercase().startsWith(normalized) }
            ?: apps.firstOrNull { it.first.lowercase().contains(normalized) || it.second.lowercase().contains(normalized) }

        if (match == null) {
            return failure("Could not find an installed app matching \"$query\". Try calling list_installed_apps to see available apps.")
        }

        val launchIntent = pm.getLaunchIntentForPackage(match.second)
            ?: return failure("App \"${match.first}\" has no launchable activity.")

        return if (startActivitySafe(launchIntent)) {
            success("Opened ${match.first}", JSONObject().put("app_name", match.first).put("package", match.second))
        } else {
            failure("Failed to launch ${match.first}.")
        }
    }

    private fun listInstalledApps(args: JSONObject): ToolExecutionResult {
        val filter = args.optString("filter", "").trim().lowercase()
        val apps = queryLaunchableApps()
            .filter { (name, pkg) ->
                filter.isBlank() || name.lowercase().contains(filter) || pkg.lowercase().contains(filter)
            }
            .take(60)

        val arr = JSONArray()
        apps.forEach { (name, pkg) ->
            arr.put(JSONObject().put("name", name).put("package", pkg))
        }
        return success(
            "Found ${apps.size} installed apps",
            JSONObject().put("apps", arr).put("count", apps.size)
        )
    }

    private fun openUrl(args: JSONObject): ToolExecutionResult {
        val rawUrl = args.optString("url", "").trim()
        if (rawUrl.isBlank()) return failure("URL is required.")
        val url = if (rawUrl.contains("://")) rawUrl else "https://$rawUrl"
        return if (startActivitySafe(Intent(Intent.ACTION_VIEW, Uri.parse(url)))) {
            success("Opened $url")
        } else {
            failure("No app found to open $url")
        }
    }

    private fun webSearch(args: JSONObject): ToolExecutionResult {
        val query = args.optString("query", "").trim()
        if (query.isBlank()) return failure("Query is required.")
        val intent = Intent(Intent.ACTION_WEB_SEARCH).apply {
            putExtra(SearchManager.QUERY, query)
        }
        val launched = startActivitySafe(intent) || startActivitySafe(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=${URLEncoder.encode(query, "UTF-8")}"))
        )
        return if (launched) {
            success("Searching web for \"$query\"")
        } else {
            failure("Could not launch web search.")
        }
    }

    private fun playMedia(args: JSONObject): ToolExecutionResult {
        val query = args.optString("query", "").trim()
        if (query.isBlank()) return failure("Media query is required.")
        val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            putExtra(SearchManager.QUERY, query)
        }
        return if (startActivitySafe(intent)) {
            success("Playing \"$query\"")
        } else {
            failure("No compatible media player app found to handle playback search.")
        }
    }

    private fun openSettings(args: JSONObject): ToolExecutionResult {
        val section = args.optString("section", "main").lowercase()
        val action = when (section) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "assistant" -> Settings.ACTION_VOICE_INPUT_SETTINGS
            "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return if (startActivitySafe(Intent(action))) {
            success("Opened $section settings")
        } else {
            failure("Could not open $section settings.")
        }
    }

    private fun setClipboard(args: JSONObject): ToolExecutionResult {
        val text = args.optString("text", "")
        val label = args.optString("label", "GravityAssist")
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        return success("Copied to clipboard")
    }

    private fun getDeviceContext(): ToolExecutionResult {
        val now = ZonedDateTime.now()
        val batteryStatus = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = batteryStatus?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val networkType = when {
            caps == null -> "offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            else -> "connected"
        }

        val data = JSONObject()
            .put("local_datetime", now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
            .put("day_of_week", now.dayOfWeek.name)
            .put("timezone", ZoneId.systemDefault().id)
            .put("battery_percent", batteryPct)
            .put("is_charging", isCharging)
            .put("network", networkType)

        return success("Read device context", data)
    }

    private fun launchAndroidIntent(args: JSONObject): ToolExecutionResult {
        val action = args.optString("action", "").trim()
        if (action.isBlank()) return failure("Intent action is required.")

        val intent = Intent(action)
        val dataUri = args.optString("data_uri", "").trim()
        val mimeType = args.optString("mime_type", "").trim()
        val packageName = args.optString("package_name", "").trim()

        when {
            dataUri.isNotBlank() && mimeType.isNotBlank() ->
                intent.setDataAndType(Uri.parse(dataUri), mimeType)
            dataUri.isNotBlank() ->
                intent.data = Uri.parse(dataUri)
            mimeType.isNotBlank() ->
                intent.type = mimeType
        }

        if (packageName.isNotBlank()) {
            intent.setPackage(packageName)
        }

        val extras = args.optJSONObject("string_extras")
        if (extras != null) {
            val keys = extras.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                intent.putExtra(key, extras.optString(key, ""))
            }
        }

        return if (startActivitySafe(intent)) {
            success("Launched intent $action")
        } else {
            failure("No app could handle intent action '$action'.")
        }
    }

    private fun readScreenUi(): ToolExecutionResult {
        val service = com.gravityassist.app.assistant.JarvisAccessibilityService.instance
            ?: return failure("Screen control is not enabled yet. Open Jarvis Settings -> Enable Screen Touch Control (Accessibility).")
        val data = service.readScreenElements()
        return if (data.optBoolean("ok", false)) {
            ToolExecutionResult(
                success = true,
                summary = "Read ${data.optInt("count")} UI elements on screen",
                payload = data
            )
        } else {
            failure(data.optString("error", "Could not read screen UI."))
        }
    }

    private fun tapScreen(args: JSONObject): ToolExecutionResult {
        val service = com.gravityassist.app.assistant.JarvisAccessibilityService.instance
            ?: return failure("Screen control is not enabled yet. Open Jarvis Settings -> Enable Screen Touch Control (Accessibility).")
        val targetText = args.optString("target_text", "").ifBlank { null }
        val x = if (args.has("x")) args.optDouble("x").toFloat() else null
        val y = if (args.has("y")) args.optDouble("y").toFloat() else null
        val (ok, msg) = service.tapByTextOrCoords(targetText, x, y)
        return if (ok) success(msg) else failure(msg)
    }

    private fun typeIntoScreen(args: JSONObject): ToolExecutionResult {
        val service = com.gravityassist.app.assistant.JarvisAccessibilityService.instance
            ?: return failure("Screen control is not enabled yet. Open Jarvis Settings -> Enable Screen Touch Control (Accessibility).")
        val text = args.optString("text", "")
        val hint = args.optString("field_hint", "").ifBlank { null }
        val (ok, msg) = service.typeIntoField(text, hint)
        return if (ok) success(msg) else failure(msg)
    }

    private fun scrollScreen(args: JSONObject): ToolExecutionResult {
        val service = com.gravityassist.app.assistant.JarvisAccessibilityService.instance
            ?: return failure("Screen control is not enabled yet. Open Jarvis Settings -> Enable Screen Touch Control (Accessibility).")
        val direction = args.optString("direction", "down")
        val (ok, msg) = service.scrollScreen(direction)
        return if (ok) success(msg) else failure(msg)
    }

    private fun pressSystemAction(args: JSONObject): ToolExecutionResult {
        val service = com.gravityassist.app.assistant.JarvisAccessibilityService.instance
            ?: return failure("Screen control is not enabled yet. Open Jarvis Settings -> Enable Screen Touch Control (Accessibility).")
        val action = args.optString("action", "back")
        val (ok, msg) = service.pressSystemAction(action)
        return if (ok) success(msg) else failure(msg)
    }

    private fun queryLaunchableApps(): List<Pair<String, String>> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        return pm.queryIntentActivities(mainIntent, 0)
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                val label = info.loadLabel(pm)?.toString().orEmpty().ifBlank { pkg }
                label to pkg
            }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }
    }

    private fun startActivitySafe(intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun parseIsoToMillis(iso: String): Long? {
        return try {
            val ldt = LocalDateTime.parse(iso.take(16))
            ldt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        } catch (_: Exception) {
            null
        }
    }

    private fun formatDuration(totalSeconds: Int): String {
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return buildList {
            if (hours > 0) add("${hours}h")
            if (minutes > 0) add("${minutes}m")
            if (seconds > 0 || isEmpty()) add("${seconds}s")
        }.joinToString(" ")
    }

    private fun success(summary: String, data: JSONObject = JSONObject()): ToolExecutionResult {
        data.put("ok", true)
        data.put("summary", summary)
        return ToolExecutionResult(success = true, summary = summary, payload = data)
    }

    private fun failure(message: String): ToolExecutionResult {
        val data = JSONObject()
            .put("ok", false)
            .put("error", message)
        return ToolExecutionResult(success = false, summary = message, payload = data)
    }
}
