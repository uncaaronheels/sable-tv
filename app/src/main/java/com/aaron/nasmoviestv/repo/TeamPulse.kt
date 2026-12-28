package com.aaron.nasmoviestv.repo

import com.aaron.nasmoviestv.core.sports.Club
import com.aaron.nasmoviestv.core.sports.HomeTeams
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class Pulse(val record: String?, val standing: String?, val score: String?, val next: String?)

private fun JsonObject.obj(k: String) = get(k) as? JsonObject ?: JsonObject(emptyMap())
private fun JsonObject.text(k: String) = (get(k) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
private fun JsonObject.rows(k: String) = (get(k) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

internal fun pulse(club: Club, details: JsonObject, board: JsonObject): Pulse {
    val team = details.obj("team")
    require(HomeTeams.clean(team.text("displayName").orEmpty()) in club.labels)
    val id = requireNotNull(team.text("id"))
    val record = team.obj("record").rows("items").firstOrNull { it.text("type") == "total" || it.text("name") == "overall" }
        ?.text("summary") ?: team.obj("record").rows("items").firstOrNull()?.text("summary")
    val game = board.rows("events").firstOrNull { event ->
        event.obj("status").obj("type").text("state") == "in" &&
            event.rows("competitions").firstOrNull()?.rows("competitors")?.any { it.obj("team").text("id") == id } == true
    }
    val score = game?.let {
        val sides = it.rows("competitions").first().rows("competitors")
        sides.joinToString("   •   ") { side -> side.obj("team").text("abbreviation").orEmpty() + " " + (side.text("score") ?: "–") } +
            "    " + it.obj("status").obj("type").text("shortDetail").orEmpty()
    }
    return Pulse(record, team.text("standingSummary"), score, team.rows("nextEvent").firstOrNull()?.text("shortName"))
}

class TeamPulse(http: OkHttpClient) {
    private val client = http.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, JsonObject>>()
    private fun get(url: String, ttl: Long): JsonObject {
        val now = System.currentTimeMillis()
        cache[url]?.let { if (now - it.first in 0 until ttl) return it.second }
        val parsed = client.newCall(Request.Builder().url(url).build()).execute().use {
            check(it.isSuccessful)
            Json.parseToJsonElement(requireNotNull(it.body).string()).jsonObject
        }
        cache[url] = now to parsed
        return parsed
    }

    suspend fun fetch(club: Club): Pulse? = withContext(Dispatchers.IO) {
        val root = "https://site.api.espn.com/apis/site/v2/sports/" + club.league.espnPath
        runCatching {
            val profile = get("$root/teams/" + club.slug, 300000L)
            val board = runCatching { get("$root/scoreboard?limit=500", 25000L) }.getOrElse { JsonObject(emptyMap()) }
            pulse(club, profile, board)
        }.getOrNull()
    }
}
