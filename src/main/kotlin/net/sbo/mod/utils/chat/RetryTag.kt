package net.sbo.mod.utils.chat

/**
 * A random tag at the end of a message that is sent again after Hypixel refused it.
 * Hypixel answers "You cannot say the same message twice!" also for messages that only differ a bit.
 * Coordinates a few blocks apart count as the same message. The tag makes the next try different enough.
 * SBO drops the tag before it reads a message.
 */
object RetryTag {
    private const val CHARS = "abcdefghijkmnpqrstuvwxyz23456789"
    private const val FIRST_LENGTH = 4
    private const val LENGTH_STEP = 2

    /** The tag with the space in front of it. */
    const val PATTERN = " ~[a-z0-9]{$FIRST_LENGTH,}"

    /** The tag with the space in front of it, at the end of a message. */
    val regex = Regex("$PATTERN$")

    /** The text of each retry of [text]. Every retry gets a new tag, a longer one each time. */
    fun retries(text: String): (Int) -> String = { attempt ->
        "${text.trimEnd()} ~${tag(FIRST_LENGTH + LENGTH_STEP * (attempt - 1))}"
    }

    /** [text] without the tag at its end. */
    fun strip(text: String): String = text.replace(regex, "")

    private fun tag(length: Int): String = String(CharArray(length) { CHARS.random() })
}
