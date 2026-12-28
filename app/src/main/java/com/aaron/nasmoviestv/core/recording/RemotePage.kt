package com.aaron.nasmoviestv.core.recording

import com.aaron.nasmoviestv.NASMoviesApp
import com.aaron.nasmoviestv.core.livetv.EpgProgramme
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response.Status
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/** Keep stream addresses and recording paths on the Shield. Browser tokens cannot use the native API. */
class RemotePage(private val app: NASMoviesApp, private val pairing: PairingManager) {
    companion object { const val DEVICE = "Sable Remote (Safari)" }
    private val html by lazy { app.assets.open("remote.html").bufferedReader().use { it.readText() } }
    private val recorder get() = app.recorder
    private data class Choice(val channel: LiveChannel, val programme: EpgProgramme?, val expires: Instant)
    private val choices = LinkedHashMap<String, Choice>()
    private fun vpn(ip: String): Boolean {
        val n = ip.split('.').map { it.toIntOrNull() ?: return false }
        return n.size == 4 && n[0] == 100 && n[1] in 64..127 && n.all { it in 0..255 }
    }

    fun serve(s: NanoHTTPD.IHTTPSession, body: String): NanoHTTPD.Response {
        fun reply(status: Status, value: Any, type: String = "application/json") =
            NanoHTTPD.newFixedLengthResponse(status, type, value.toString()).apply {
                addHeader("Cache-Control", "no-store")
                addHeader("X-Content-Type-Options", "nosniff")
                addHeader("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'; form-action 'none'; base-uri 'none'")
            }
        fun error(status: Status, msg: String) = reply(status, JSONObject().put("error", msg))
        val host = s.headers["host"].orEmpty()
        if (!app.settings.value.recorderApiEnabled || !vpn(host.substringBefore(':')) ||
            (!vpn(s.remoteIpAddress) && s.remoteIpAddress != "127.0.0.1"))
            return error(Status.FORBIDDEN, "Use the Shield’s Tailscale IPv4 address.")
        if (s.uri == "/" && s.method == NanoHTTPD.Method.GET) return reply(Status.OK, html, "text/html; charset=utf-8")
        if (s.uri != "/remote" || s.method != NanoHTTPD.Method.POST || s.headers["x-sable"] != "1" ||
            s.headers["origin"]?.let { it != "http://$host" } == true || body.length > 1024)
            return error(Status.FORBIDDEN, "Invalid request.")
        return try {
            val req = JSONObject(body)
            val op = req.getString("op")
            if (op == "pair") return reply(Status.OK, JSONObject().put("token", pairing.pair(req.getString("code"), DEVICE)))
            if (pairing.authorize(s.headers["authorization"])?.name != DEVICE)
                return error(Status.UNAUTHORIZED, "Enter a fresh pairing code from your Shield.")
            val result = when (op) {
                "status" -> status()
                "search" -> search(req.getString("q").trim().take(80))
                "record" -> schedule(req)
                "forget" -> { pairing.unpair(DEVICE); JSONObject() }
                else -> return error(Status.BAD_REQUEST, "Unknown action.")
            }
            reply(Status.OK, result)
        } catch (_: PairingManager.WrongCode) {
            error(Status.FORBIDDEN, "Check the six digits on your Shield.")
        } catch (_: PairingManager.LockedOut) {
            error(Status.FORBIDDEN, "Too many attempts. Wait one minute.")
        } catch (e: ScheduleException) {
            error(Status.BAD_REQUEST, e.message ?: "Check your schedule.")
        } catch (_: Exception) {
            error(Status.INTERNAL_ERROR, "Could not confirm. Refresh the schedule before retrying.")
        }
    }

    private fun status(): JSONObject {
        val state = recorder.state.value
        val rs = app.settings.value.recorder
        val jobs = JSONArray()
        val (active, past) = state.jobs.partition { it.status.isActive || it.status == JobStatus.UPLOADING }
        (active.sortedBy { it.recordStart } + past.sortedByDescending { it.recordStart }.take(8)).forEach {
            jobs.put(JSONObject().put("title", it.title).put("channel", it.channelName)
                .put("start", it.recordStart.toEpochMilli()).put("end", it.recordEnd.toEpochMilli())
                .put("status", it.status.name).put("conflict", it.isConflict))
        }
        return JSONObject().put("jobs", jobs).put("channels", app.liveTv.channelCount())
            .put("destination", (rs.apiDestination ?: rs.defaultDestination)?.kind?.name ?: "NAS")
    }

    private fun search(q: String): JSONObject {
        if (q.length < 2) throw ScheduleException("Enter at least two characters.")
        val found = runBlocking { app.liveTv.search(q) }
        val rows = JSONArray()
        val now = Instant.now()
        fun row(ch: LiveChannel, p: EpgProgramme?) {
            val key = UUID.randomUUID().toString()
            synchronized(choices) {
                if (choices.size >= 600) choices.remove(choices.keys.first())
                choices[key] = Choice(ch, p, now.plusSeconds(900))
            }
            val item = JSONObject().put("id", key).put("channel", ch.name)
            if (p != null) item.put("title", p.title).put("detail", listOfNotNull(p.subtitle, p.desc?.take(180)).joinToString(" · "))
                .put("start", p.start.toEpochMilli()).put("end", p.end.toEpochMilli()).put("replay", p.previouslyShown)
            rows.put(item)
        }
        found.programmes.filter { it.second.end > now }.take(100).forEach { row(it.first, it.second) }
        found.channels.take(40).forEach { row(it, null) }
        return JSONObject().put("rows", rows)
    }

    private fun schedule(req: JSONObject): JSONObject {
        val id = req.getString("id")
        val now = Instant.now()
        val picked = synchronized(choices) { choices[id] }?.takeIf { it.expires > now }
            ?: throw ScheduleException("Search again for a fresh listing.")
        val ch = app.liveTv.channels.value.firstOrNull { it.key == picked.channel.key && it.name == picked.channel.name }
            ?: throw ScheduleException("Channel changed. Search again.")
        val p = picked.programme?.let { it.copy(stop = it.end) } ?: run {
            val minutes = req.getInt("minutes")
            if (minutes !in listOf(5, 30, 60, 120, 180, 240, 300)) throw ScheduleException("Choose a duration.")
            EpgProgramme("", now, now.plusSeconds(minutes * 60L), ch.name)
        }
        val rs = app.settings.value.recorder
        val pad = if (picked.programme == null) RecordingPadding(0.0, 0.0)
            else if (req.optBoolean("extra")) rs.padding.copy(after = 3600.0) else rs.padding
        val rule = RecordingRule.once(p, ch, null).copy(padding = pad)
        val job = recorder.addRemote(rule)
        synchronized(choices) { choices.remove(id) }
        return JSONObject().put("title", job.title).put("end", job.recordEnd.toEpochMilli())
    }
}
