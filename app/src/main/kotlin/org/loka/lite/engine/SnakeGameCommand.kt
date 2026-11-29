package org.loka.lite.engine

object SnakeGameCommand {
    private val secretPhrase = Regex("""(?i)^\s*i\s+want\s+to\s+play[.!?]*\s*$""")

    fun matches(text: String): Boolean = secretPhrase.matches(text)
}
