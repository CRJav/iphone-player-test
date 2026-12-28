package com.nuvio.app.features.addons

/** An add-on's address often holds the viewer's keys, so none belongs in a log or a message. */
internal fun withoutAddresses(message: String): String =
    // The JSON reader quotes a piece of the answer, which can start in the middle of an address.
    message.substringBefore(JSON_INPUT).replace(ADDRESS, "…").trim()

internal fun Throwable.messageWithoutAddresses(): String? =
    message?.let { withoutAddresses(it) }?.takeIf(String::isNotBlank)

/** The same failure, without any address in its message or in those of its causes. */
internal fun Throwable.withoutAddresses(): Throwable {
    val clean = generateSequence(this) { it.cause }.take(MAX_CAUSES).none { error ->
        val message = error.message.orEmpty()
        ADDRESS.containsMatchIn(message) || JSON_INPUT in message
    }
    return if (clean) this else AddonRequestFailed(messageWithoutAddresses() ?: this::class.simpleName.orEmpty())
}

internal class AddonRequestFailed(message: String) : IllegalStateException(message)

private const val JSON_INPUT = "JSON input:"
private const val MAX_CAUSES = 8
private val ADDRESS = Regex("""[a-z][a-z0-9+.-]*://[^\s"<>]+""", RegexOption.IGNORE_CASE)
