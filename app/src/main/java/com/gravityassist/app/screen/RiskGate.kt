package com.gravityassist.app.screen

/**
 * Stops Jarvis from sending, buying or deleting on its own. A risky tap is refused until Jarvis has
 * finished asking and the user has replied, so the model cannot simply claim it was confirmed.
 */
class RiskGate {

    private enum class Stage { ASKING, WAITING_FOR_USER, USER_REPLIED }

    private var pendingLabel: String? = null
    private var stage = Stage.ASKING

    /** True if the action may go ahead now. An approval works once, for the same target. */
    @Synchronized
    fun allow(label: String, userConfirmed: Boolean): Boolean {
        if (!isRisky(label)) return true
        val key = label.trim().lowercase()
        if (userConfirmed && stage == Stage.USER_REPLIED && pendingLabel == key) {
            pendingLabel = null
            stage = Stage.ASKING
            return true
        }
        pendingLabel = key
        stage = Stage.ASKING
        return false
    }

    @Synchronized
    fun onJarvisFinishedSpeaking() {
        if (pendingLabel != null && stage == Stage.ASKING) stage = Stage.WAITING_FOR_USER
    }

    @Synchronized
    fun onUserSpoke() {
        if (pendingLabel != null && stage == Stage.WAITING_FOR_USER) stage = Stage.USER_REPLIED
    }

    companion object {
        private val RISKY = Regex(
            "\\b(send|pay|buy|purchase|check ?out|place (your |my )?order|order now|submit|delete|remove|erase|" +
                "uninstall|factory reset|transfer|donate|subscribe|unsubscribe|publish|post|tweet|book now|" +
                "confirm|authori[sz]e|call now|share now)\\b",
            RegexOption.IGNORE_CASE
        )

        fun isRisky(label: String): Boolean {
            val clean = label.trim().replace('_', ' ')
            val match = RISKY.find(clean) ?: return false
            // Buttons are short. A long label is usually message text that happens to contain the word.
            return clean.length <= 48 || match.range.first == 0
        }
    }
}
