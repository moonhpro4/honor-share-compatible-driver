package app.hscd.utils

import kotlinx.serialization.json.Json

val JsonWithUnknownKeys = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}

/** For what we send: always include every field, as the original protocol does. */
val WireJson = Json { encodeDefaults = true }

/** Some phones put a few bytes around the JSON. */
fun jsonPart(data: ByteArray): String {
    val s = data.decodeToString()
    val from = s.indexOf('{')
    val to = s.lastIndexOf('}')
    require(from in 0..<to) { "no JSON in ${data.size} bytes" }
    return s.substring(from, to + 1)
}
