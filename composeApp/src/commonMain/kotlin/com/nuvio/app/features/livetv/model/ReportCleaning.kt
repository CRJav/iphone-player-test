package com.nuvio.app.features.livetv.model

import com.nuvio.app.features.addons.withoutAddresses

/**
 * [text] without web addresses and logins: people paste the report into chats, and an address often
 * holds the viewer's login. A piece without its beginning ("/name/word/12") can't be told from
 * ordinary text. Most lines have none of the signs, so they are only looked at, not searched.
 */
internal fun withoutLogins(text: String): String {
    var clean = text
    if ("://" in clean || "JSON input:" in clean) clean = withoutAddresses(clean)
    if (":\\" in clean) clean = clean.replace(ESCAPED_ADDRESS, "…")
    if ('%' in clean) clean = clean.replace(ENCODED_ADDRESS, "…")
    if ('@' in clean) clean = clean.replace(LOGIN_AT_HOST, "…")
    if ('/' in clean) clean = clean.replace(HOST_WITH_PATH, "…")
    if ("\":" in clean) clean = clean.replace(SECRET_FIELD) { "${it.groupValues[1]}\"…\"" }
    if (clean.contains("token", ignoreCase = true) || clean.contains("authorization", ignoreCase = true)) {
        clean = clean.replace(SECRET_HEADER) { "${it.groupValues[1]}…" }
    }
    if ('=' in clean) clean = clean.replace(NAMED_SECRET) { "${it.groupValues[1]}=…" }
    return clean
}

/** An address inside JSON text: "http:\/\/host\/name\/word". */
private val ESCAPED_ADDRESS = Regex("""[a-z][a-z0-9+.-]*:(?:\\+/){2}[^\s"<>]*""", RegexOption.IGNORE_CASE)
private val ENCODED_ADDRESS = Regex("""[a-z][a-z0-9+.-]*%3a%2f%2f[^\s"<>]*""", RegexOption.IGNORE_CASE)
private val LOGIN_AT_HOST = Regex("""[^\s"'<>(]+:[^\s"'<>]*@[^\s"'<>]*""")

/** A name with a dot and an ending of letters, a number address or this device; "5.1/7.1" and "3/6" are none. */
private val HOST_WITH_PATH = Regex(
    """\b(?:(?:[a-z0-9-]+\.)+[a-z]{2,}|\d{1,3}(?:\.\d{1,3}){3}|localhost)(?::\d+)?/[^\s"'<>]*""",
    RegexOption.IGNORE_CASE,
)
private const val SECRET_NAME =
    """(?:[a-z0-9]+[_-])*(?:username|user|password|passwd|pass|pwd|token|apikey|key|auth|authorization|mac|secret|signature|sig)"""

/** A JSON field with a text or a number: {"password":"word". Without the { or , it can be a playlist's name: "Mac": 1204. */
private val SECRET_FIELD = Regex(
    """([{,]\s*"$SECRET_NAME":\s*)(?:"[^"\\]*(?:\\.[^"\\]*)*"?|\d[^\s,}\]]*)""",
    RegexOption.IGNORE_CASE,
)

/** Only these two names with a colon: "key: ", "user: " or "pass: " is also ordinary English. */
private val SECRET_HEADER = Regex(
    """\b((?:[a-z0-9]+[_-])*(?:token|authorization)(?:=|:[ \t]*))(?:(?:Bearer|Basic)[ \t]+)?(?:"[^"]*"?|'[^']*'?|[^\s&"']+)""",
    RegexOption.IGNORE_CASE,
)
private val NAMED_SECRET = Regex(
    """\b($SECRET_NAME)=(?:"[^"]*"?|'[^']*'?|[^\s&"']+)""",
    RegexOption.IGNORE_CASE,
)
