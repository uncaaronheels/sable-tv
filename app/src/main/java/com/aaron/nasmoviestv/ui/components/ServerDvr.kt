package com.aaron.nasmoviestv.ui.components

import com.aaron.nasmoviestv.core.recording.RecordingPadding
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal object ServerDvr {
    private val live = Regex("/sable-v1/([A-Za-z0-9_-]{32,})/live/([A-Za-z0-9_-]+)\\.ts")
    private val client by lazy {
        OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(12, TimeUnit.SECONDS).build()
    }

    fun endpoint(stream: String): HttpUrl? {
        val url = stream.toHttpUrlOrNull() ?: return null
        val match = live.matchEntire(url.encodedPath) ?: return null
        return url.newBuilder().query(null).fragment(null)
            .encodedPath("/sable-v1/${match.groupValues[1]}/record/${match.groupValues[2]}").build()
    }

    fun submit(url: HttpUrl, req: RecordFlow.Request, padding: RecordingPadding): String {
        val p = req.programme
        val body = JSONObject().put("start", p.start.epochSecond - padding.before.toLong())
            .put("end", p.end.epochSecond + padding.after.toLong()).put("title", p.title)
        val request = Request.Builder().url(url)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return client.newCall(request).execute().use { response ->
            check(response.isSuccessful)
            val job = JSONObject(response.body!!.string())
            val state = job.getString("state")
            check(state == "scheduled" || state == "recording")
            "Server DVR #${job.getLong("id")} · $state"
        }
    }
}
