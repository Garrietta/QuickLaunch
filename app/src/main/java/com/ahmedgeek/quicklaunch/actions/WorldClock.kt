package com.ahmedgeek.quicklaunch.actions

import com.ahmedgeek.quicklaunch.search.TextNormalizer
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** "time in tokyo", "london time". Cities come from the time zone names every phone has. Pure Kotlin. */
object WorldClock {
    class Answer(val place: String, val there: ZonedDateTime, /** Days ahead of (+) or behind (-) here. */ val dayShift: Int, val offsetMinutes: Int)

    /** Places people ask for that no zone is named after. */
    private val ALIASES = mapOf(
        "nyc" to "America/New_York", "new york city" to "America/New_York", "boston" to "America/New_York",
        "miami" to "America/New_York", "atlanta" to "America/New_York", "washington" to "America/New_York",
        "washington dc" to "America/New_York", "philadelphia" to "America/New_York", "orlando" to "America/New_York",
        "dallas" to "America/Chicago", "houston" to "America/Chicago", "austin" to "America/Chicago", "texas" to "America/Chicago",
        "minneapolis" to "America/Chicago", "nashville" to "America/Chicago", "salt lake city" to "America/Denver",
        "la" to "America/Los_Angeles", "san francisco" to "America/Los_Angeles", "sf" to "America/Los_Angeles",
        "seattle" to "America/Los_Angeles", "portland" to "America/Los_Angeles", "san diego" to "America/Los_Angeles",
        "las vegas" to "America/Los_Angeles", "vegas" to "America/Los_Angeles", "california" to "America/Los_Angeles",
        "hawaii" to "Pacific/Honolulu", "alaska" to "America/Anchorage", "montreal" to "America/Toronto", "ottawa" to "America/Toronto",
        "calgary" to "America/Edmonton", "uk" to "Europe/London", "england" to "Europe/London", "scotland" to "Europe/London",
        "ireland" to "Europe/Dublin", "france" to "Europe/Paris", "germany" to "Europe/Berlin", "munich" to "Europe/Berlin",
        "frankfurt" to "Europe/Berlin", "hamburg" to "Europe/Berlin", "spain" to "Europe/Madrid", "barcelona" to "Europe/Madrid",
        "italy" to "Europe/Rome", "milan" to "Europe/Rome", "venice" to "Europe/Rome", "netherlands" to "Europe/Amsterdam",
        "belgium" to "Europe/Brussels", "switzerland" to "Europe/Zurich", "geneva" to "Europe/Zurich", "austria" to "Europe/Vienna",
        "sweden" to "Europe/Stockholm", "norway" to "Europe/Oslo", "denmark" to "Europe/Copenhagen", "finland" to "Europe/Helsinki",
        "poland" to "Europe/Warsaw", "krakow" to "Europe/Warsaw", "greece" to "Europe/Athens", "portugal" to "Europe/Lisbon",
        "turkey" to "Europe/Istanbul", "ukraine" to "Europe/Kyiv", "japan" to "Asia/Tokyo", "osaka" to "Asia/Tokyo", "kyoto" to "Asia/Tokyo",
        "korea" to "Asia/Seoul", "south korea" to "Asia/Seoul", "china" to "Asia/Shanghai", "beijing" to "Asia/Shanghai",
        "shenzhen" to "Asia/Shanghai", "india" to "Asia/Kolkata", "delhi" to "Asia/Kolkata", "new delhi" to "Asia/Kolkata",
        "mumbai" to "Asia/Kolkata", "bangalore" to "Asia/Kolkata", "chennai" to "Asia/Kolkata", "hyderabad" to "Asia/Kolkata",
        "pakistan" to "Asia/Karachi", "lahore" to "Asia/Karachi", "thailand" to "Asia/Bangkok", "vietnam" to "Asia/Ho_Chi_Minh",
        "hanoi" to "Asia/Bangkok", "philippines" to "Asia/Manila", "indonesia" to "Asia/Jakarta", "bali" to "Asia/Makassar",
        "malaysia" to "Asia/Kuala_Lumpur", "abu dhabi" to "Asia/Dubai", "uae" to "Asia/Dubai", "israel" to "Asia/Jerusalem",
        "tel aviv" to "Asia/Jerusalem", "saudi arabia" to "Asia/Riyadh", "egypt" to "Africa/Cairo", "kenya" to "Africa/Nairobi",
        "nigeria" to "Africa/Lagos", "south africa" to "Africa/Johannesburg", "cape town" to "Africa/Johannesburg",
        "canberra" to "Australia/Sydney", "new zealand" to "Pacific/Auckland", "wellington" to "Pacific/Auckland",
        "brazil" to "America/Sao_Paulo", "rio" to "America/Sao_Paulo", "rio de janeiro" to "America/Sao_Paulo",
        "argentina" to "America/Argentina/Buenos_Aires", "buenos aires" to "America/Argentina/Buenos_Aires", "chile" to "America/Santiago",
        "peru" to "America/Lima", "colombia" to "America/Bogota", "mexico" to "America/Mexico_City", "cancun" to "America/Cancun",
        "utc" to "UTC", "gmt" to "UTC", "zulu" to "UTC",
    )

    private val PATTERNS = listOf(
        Regex("""^(?:what(?:'s| is)? (?:the )?)?(?:current )?(?:local )?time (?:is it )?(?:now )?(?:in|at) (.+)$"""),
        Regex("""^what time is it in (.+)$"""),
        Regex("""^(.+?) time(?: now)?$"""),
    )

    private val zones: Map<String, String> by lazy {
        val m = HashMap<String, String>()
        for (id in ZoneId.getAvailableZoneIds()) {
            if (!id.contains('/') || id.startsWith("Etc/") || id.startsWith("SystemV/") || id.startsWith("US/")) continue
            m.putIfAbsent(id.substringAfterLast('/').replace('_', ' ').lowercase(), id)
        }
        m
    }

    fun answer(raw: String, now: Instant = Instant.now(), here: ZoneId = ZoneId.systemDefault()): Answer? {
        val s = raw.trim().lowercase().removeSuffix("?").trim()
        if (!s.contains("time") || s.length > 60) return null
        for (p in PATTERNS) {
            val typed = p.matchEntire(s)?.groupValues?.get(1)?.removeSuffix(" right now")?.removeSuffix(" now") ?: continue
            val name = TextNormalizer.normalize(typed)
            val id = ALIASES[name] ?: zones[name] ?: continue
            val zone = try {
                ZoneId.of(id)
            } catch (e: Exception) {
                continue
            }
            val there = now.atZone(zone)
            val local = now.atZone(here)
            val place = if (name.length <= 3) name.uppercase() else name.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
            return Answer(
                place, there,
                ChronoUnit.DAYS.between(local.toLocalDate(), there.toLocalDate()).toInt(),
                (there.offset.totalSeconds - local.offset.totalSeconds) / 60,
            )
        }
        return null
    }

    /** "9 hours ahead", "3 hr 30 min behind", "same time as here". */
    fun offsetText(minutes: Int): String {
        if (minutes == 0) return "Same time as here"
        val a = Math.abs(minutes)
        val h = a / 60
        val m = a % 60
        val size = when {
            m == 0 -> if (h == 1) "1 hour" else "$h hours"
            h == 0 -> "$m minutes"
            else -> "$h hr $m min"
        }
        return size + if (minutes > 0) " ahead" else " behind"
    }
}
