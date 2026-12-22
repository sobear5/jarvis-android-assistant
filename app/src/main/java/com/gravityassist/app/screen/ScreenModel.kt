package com.gravityassist.app.screen

/** One thing on screen that Jarvis can refer to by [id]. Bounds are in real screen pixels. */
data class ScreenElement(
    val id: Int,
    val kind: String,
    val label: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val state: List<String> = emptyList()
) {
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    fun contains(x: Float, y: Float) = x >= left && x < right && y >= top && y < bottom
    private val area: Long get() = (right - left).toLong() * (bottom - top)

    companion object {
        fun smallestAt(elements: List<ScreenElement>, x: Float, y: Float): ScreenElement? =
            elements.filter { it.contains(x, y) }.minByOrNull { it.area }
    }
}

data class ScreenText(val packageName: String, val elements: List<ScreenElement>, val truncated: Boolean) {

    /** Compact text costs the model far less than JSON objects with coordinates. */
    fun render(): String = buildString {
        elements.forEach { e ->
            append('[').append(e.id).append("] ").append(e.kind)
            if (e.label.isNotEmpty()) append(" \"").append(e.label).append('"')
            if (e.state.isNotEmpty()) append(" (").append(e.state.joinToString(", ")).append(')')
            append('\n')
        }
        if (truncated) append("(more elements not listed; scroll to see them)\n")
        if (elements.isEmpty()) append("(this app exposes no readable elements)\n")
    }.trimEnd()

    /** Used to tell whether an action changed anything. */
    fun signature(): Int = 31 * packageName.hashCode() +
        elements.map { listOf(it.kind, it.label, it.state, it.left, it.top) }.hashCode()

    /** Exact label first, then the shortest label containing the text, preferring things you can press. */
    fun findByText(query: String): ScreenElement? {
        val wanted = query.trim().lowercase()
        if (wanted.isEmpty()) return null
        fun best(list: List<ScreenElement>) = list.firstOrNull { it.kind != "text" } ?: list.firstOrNull()
        return best(elements.filter { it.label.lowercase() == wanted })
            ?: best(elements.filter { it.label.lowercase().contains(wanted) }.sortedBy { it.label.length })
    }
}
