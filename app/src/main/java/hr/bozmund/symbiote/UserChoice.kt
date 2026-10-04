package hr.bozmund.symbiote

/**
 * A `[USER_CHOICE]` block in an assistant message: the question the model asks and its numbered
 * options. The chat shows the options as buttons while the question is open; the same text
 * block is what the Konsole picker (model-choice-picker extension) is built from.
 */
data class UserChoice(
    val before: String,
    val question: String,
    val options: List<String>,
    val after: String,
) {
    companion object {
        private val BLOCK = Regex("""\[USER_CHOICE\]\s*Question:\s*([^\n]+)\n([\s\S]*?)\[/USER_CHOICE\]""")
        private val OPTION = Regex("""^\s*\d+[.)]\s+(.+)$""", RegexOption.MULTILINE)

        /** The block of [text], or null when there is none (or it has fewer than 2 / more than 6 options). */
        fun parse(text: String): UserChoice? {
            val m = BLOCK.find(text) ?: return null
            val options = OPTION.findAll(m.groupValues[2]).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()
            if (options.size < 2 || options.size > 6) return null
            return UserChoice(
                before = text.substring(0, m.range.first).trim(),
                question = m.groupValues[1].trim(),
                options = options,
                after = text.substring(m.range.last + 1).trim(),
            )
        }

        /** The message that answers [option], the same one the Konsole picker sends. */
        fun answer(option: String): String = "My choice: $option"

        /** While a reply streams, hide a block that is still being written. */
        fun hideUnfinished(text: String): String {
            val i = text.indexOf("[USER_CHOICE]")
            return if (i < 0) text else text.substring(0, i).trimEnd()
        }
    }
}

/**
 * Pi emits message_start and message_end for every user message. Only one of them may add the
 * row, and a message the app already showed (its local echo) adds none: consuming the echo at
 * the start used to leave the end event to add a second copy.
 */
internal class UserMessageDedup(private val consumeEcho: (String) -> Boolean) {
    private var startedText: String? = null

    /** True when the row for this user message still has to be added. */
    fun shouldAddAtStart(text: String): Boolean {
        startedText = text
        return !consumeEcho(text)
    }

    fun shouldAddAtEnd(text: String): Boolean {
        val repeat = startedText == text
        startedText = null
        return !repeat && !consumeEcho(text)
    }
}
