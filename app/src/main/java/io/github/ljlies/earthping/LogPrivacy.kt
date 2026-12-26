package io.github.ljlies.earthping

import android.content.Context
import io.github.ljlies.earthping.feed.FeedAddress
import io.github.ljlies.earthping.provider.Endpoint
import io.github.ljlies.earthping.provider.Providers
import io.github.ljlies.earthping.provider.SourcePolicy

/**
 * Takes private data out of the diagnostics before they are shared. The log is already written
 * (and may come from an older version), so this goes by what its lines look like: a new log line
 * with a place, a distance from the user, an ID or a server's address needs a rule here and a line
 * in LogPrivacyTest.
 *
 * The earthquakes themselves stay in: without them the log says little about the alerts.
 */
class LogPrivacy(placeNames: Collection<String>, private val servers: Collection<String>) {
    private val names = placeNames.map { it.trim() }.filter { it.length > 1 }.distinct().sortedByDescending { it.length }

    /** What is about the user's position and watched places. */
    fun withoutPlaces(text: String): String {
        var t = text
            .replace(TOPIC, "ea.…")
            .replace(MATCH) { it.groupValues[1] + (it.groupValues[2].takeIf { p -> p in NOT_PLACES } ?: PLACE) }
            .replace(SPOKEN) { it.groupValues[1] + "(text left out)" } // it says how far the earthquake is
            .replace(DISTANCES, "distance changed")
        for (n in names) t = t.replace(Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(n) + "(?![\\p{L}\\p{N}])"), PLACE)
        return t
    }

    /** The push identity, message IDs, network addresses and the servers the user added. */
    fun withoutIds(text: String): String {
        val hosts = (servers + SERVER.findAll(text).map { it.groupValues[1] })
            .map { hostOf(it) }.filter { it.isNotEmpty() && it.lowercase() !in KNOWN }.distinct().sortedByDescending { it.length }
        var t = text.replace(IDENTITY, "$1…").replace(PID, "pid=…")
        for (h in hosts) {
            t = t.replace(Regex("(wss?|https?)://" + Regex.escape(h) + "\\S*", RegexOption.IGNORE_CASE), "$1://$SERVER_NAME")
                .replace(Regex("(?<![\\w.-])" + Regex.escape(h) + "(?![\\w-])", RegexOption.IGNORE_CASE), SERVER_NAME)
        }
        return t.replace(IPV4, "(address)").replace(IPV6, "(address)")
    }

    companion object {
        private const val PLACE = "(place)"
        private const val SERVER_NAME = "(server)"
        private val NOT_PLACES = setOf("my location", "unknown", "anywhere")
        private val TOPIC = Regex("\\bea\\.[0-9a-fA-F]+")
        /** "Alert … -> Rome" and "Feed: … -> Rome" */
        private val MATCH = Regex("^(\\S+ \\S+  (?:Alert|Feed:) .* -> )(.*)$", RegexOption.MULTILINE)
        private val SPOKEN = Regex("^(\\S+ \\S+  Speaking(?: \\([^)]*\\))?: ).*$", RegexOption.MULTILINE)
        private val DISTANCES = Regex("\\d+ → \\d+ km")
        private val IDENTITY = Regex("(Registered identity )\\S+")
        private val PID = Regex("pid=[^)\\s]+")
        private val SERVER = Regex("(?:Feed: connect(?:ing|ed) to|Push: new endpoint at|Push from) (\\S+)")
        private val IPV4 = Regex("(?<![\\w.])\\d{1,3}(?:\\.\\d{1,3}){3}(?![\\w.]*\\w)")
        private val IPV6 = Regex("(?<![\\w:])(?:(?:[0-9a-fA-F]{1,4}:){3,7}[0-9a-fA-F]{0,4}|(?:[0-9a-fA-F]{1,4}(?::[0-9a-fA-F]{1,4})*)?::[0-9a-fA-F:]*)(?![\\w:])")

        private fun hostOf(address: String) = address.substringAfter("://").substringBefore('/').substringBefore('?')
            .substringAfterLast('@').trimEnd(':').let { if (it.startsWith("[")) it else it.substringBefore(':') }

        /** The servers and names the app comes with: no secret. */
        private val KNOWN by lazy {
            Providers.byId.values.flatMap { p ->
                listOf(p.displayName.substringBefore(' ')) +
                    ((p.endpoint as? Endpoint.Fixed)?.let { it.aliases + it.url } ?: emptyList()).map { hostOf(it) }
            }.map { it.lowercase() }.toSet()
        }

        private val USER_INFO = Regex("(://)[^/\\s@]+@")
        private val QUERY = Regex("((?:wss?|https?)://[^\\s?#]+)[?#]\\S*")

        /** Without the parts of a URL that can hold a password or a token: these are never logged or shared. */
        fun withoutSecrets(text: String) = text.replace(USER_INFO, "$1").replace(QUERY, "$1")

        fun of(context: Context): LogPrivacy {
            val prefs = Prefs(context)
            return LogPrivacy(
                prefs.watchedPlaces.map { it.place.name } + listOfNotNull(prefs.manualLocationName),
                SourcePolicy(prefs).approved.values + listOfNotNull(FeedAddress.url(prefs.feedServer)),
            )
        }
    }
}
