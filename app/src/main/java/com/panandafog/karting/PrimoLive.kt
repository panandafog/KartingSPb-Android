package com.panandafog.karting

import kotlinx.coroutines.*
import okhttp3.*
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class PrimoPit(val id: Int, val lap: Int?, val duration: Int)

internal data class PrimoLiveDetails(
    val driver: Driver, val pits: List<PrimoPit>, val member: String?,
    val lapsAvailable: Boolean, val infoAvailable: Boolean
) {
    // When only one request fails, retain the last data for that part of the same heat.
    fun retaining(previous: PrimoLiveDetails?): PrimoLiveDetails = if (previous == null) this else copy(
        driver = if (lapsAvailable) driver else previous.driver,
        pits = if (infoAvailable) pits else previous.pits,
        member = if (infoAvailable) member else previous.member
    )
}

internal class PrimoLiveTarget(val initial: Board, val selected: LiveRow) {
    private val target = DisplayTarget(Club.PRIMO, initial, selected)

    fun current(board: Board?): LiveRow? {
        if (board == null || initial.raceID.isNullOrBlank()) return null
        val row = target.resolve(board) ?: return null
        if (selected.name != "–" && row.name != selected.name) return null
        return row
    }

    private fun input() = JSONObject().put("raceID", initial.raceID).put("driverID", selected.id)

    fun route(limit: Int) = JSONObject(Primo.call("liveRequest", input().put("limit", limit)))

    fun decode(laps: String?, info: String?): PrimoLiveDetails {
        val data = JSONObject(Primo.call("liveDetails", input().put("laps", laps).put("info", info)))
        val driver = Archive.decodeDrivers(data.getJSONArray("rows").toString()).single().copy(name = selected.name)
        val pits = data.getJSONArray("pits").objects().map {
            PrimoPit(it.getInt("id"), it.positive("lap"), it.getInt("duration"))
        }
        return PrimoLiveDetails(driver, pits, data.value("member"), data.getBoolean("lapsAvailable"),
            data.getBoolean("infoAvailable"))
    }

    suspend fun lookupMember(transport: suspend (Request) -> String = ::fetchDetail): String? =
        withContext(Dispatchers.IO) {
            val info = transport(request(route(1), "info"))
            decode(null, info).member
        }

    private fun request(route: JSONObject, key: String): Request {
        val form = FormBody.Builder().add("port", route.getString("port"))
            .add("request", route.getString(key)).build()
        return Request.Builder().url(route.getString("url")).post(form)
            .header("Origin", route.getString("origin")).build()
    }

    suspend fun load(limit: Int, transport: suspend (Request) -> String = ::fetchDetail): PrimoLiveDetails =
        withContext(Dispatchers.IO) {
            val route = route(limit)
            suspend fun read(key: String) = optionalPrimo {
                transport(request(route, key))
            }
            val laps = async { read("laps") }
            val info = async { read("info") }
            decode(laps.await(), info.await())
        }
}

// Public timing has no dependency on the cabinet cookie store.
private val detailsClient = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS)
    .followRedirects(false).retryOnConnectionFailure(false).build()

private suspend fun fetchDetail(request: Request): String = suspendCancellableCoroutine { result ->
    val call = detailsClient.newCall(request)
    result.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = result.resumeWithException(e)

        override fun onResponse(call: Call, response: Response) {
            try {
                val text = response.use {
                    if (!it.isSuccessful) throw IOException("Timing unavailable")
                    it.body?.bounded()?.string() ?: throw IOException("Missing timing response")
                }
                result.resume(text)
            } catch (e: IOException) {
                result.resumeWithException(e)
            }
        }
    })
}
