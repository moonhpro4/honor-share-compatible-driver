package app.hscd.utils

/**
 * A shared link, wrapped in a tiny web page. Honor phones receive shared text as a file, and this is
 * one that opens the link (in its app, such as YouTube) with a tap.
 */
data class LinkFile(val name: String, val content: String) {
    companion object {
        private val URL = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

        /** Null unless the text contains exactly one link. */
        fun from(text: String, title: String?, openLabel: String): LinkFile? {
            val url = URL.findAll(text).map { it.value }.singleOrNull() ?: return null
            val label = title?.trim()?.ifEmpty { null } ?: text.replace(url, "").trim().ifEmpty { url }
            val fileName = label.takeIf { it != url }.orEmpty()
                .replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), " ").trim().take(60).trim()
                .trimStart('.').ifEmpty { "Link" }
            val href = escape(url)
            return LinkFile(
                "$fileName.html",
                "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" +
                    "<meta name=\"viewport\" content=\"width=device-width\">" +
                    "<title>${escape(label)}</title>" +
                    "<meta http-equiv=\"refresh\" content=\"0;url=$href\"></head>" +
                    "<body style=\"font:20px sans-serif;text-align:center;padding:3em 1em\">" +
                    "<p>${escape(label)}</p><p><a href=\"$href\">${escape(openLabel)}</a></p></body></html>"
            )
        }

        private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;")
            .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
    }
}
