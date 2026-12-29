package com.via.himalaya.data.repository

import com.via.himalaya.data.local.NavigatorDao
import com.via.himalaya.data.local.RecordedTrailDao
import com.via.himalaya.data.models.RecordedTrail
import com.via.himalaya.data.models.RecordedTrailSummary
import com.via.himalaya.data.models.TrailLineDto
import com.via.himalaya.data.models.TrailPoint
import com.via.himalaya.data.models.TrailSummaryDto
import com.via.himalaya.data.models.VResponse
import com.via.himalaya.data.remote.ApiConfig
import com.via.himalaya.domain.HikeRecorder
import com.via.himalaya.domain.NetworkMonitor
import com.via.himalaya.domain.TRAIL_TREK_ID
import com.via.himalaya.domain.repo.AuthRepository
import com.via.himalaya.domain.repo.TrekRepository
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.headers
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.flow.Flow
import kotlin.coroutines.cancellation.CancellationException

/** How a refresh of "My trails" went. */
enum class TrailsRefresh { UPDATED, OFFLINE, FAILED }

/**
 * "My trails": the user's recorded trails, kept on the phone and brought up to
 * date from the server (web repo, app/api/navigator-trek/trails). The phone's
 * copy is always what is shown, so the list works offline.
 */
class RecordedTrailRepository(
    private val dao: RecordedTrailDao,
    private val navigatorDao: NavigatorDao,
    private val trekRepository: TrekRepository,
    private val authRepository: AuthRepository,
    private val recorder: HikeRecorder,
    private val network: NetworkMonitor,
    private val apiClient: HttpClient,
    private val apiConfig: ApiConfig,
) {
    fun trails(): Flow<List<RecordedTrailSummary>> = dao.observeSummaries()

    fun trail(id: String): Flow<RecordedTrail?> = dao.observe(id)

    /**
     * Keeps the trails still waiting to upload (so they show offline), then,
     * with internet, uploads them first and brings the list up to date with the
     * server's: a trail missing here, or with more points there, gets its line.
     */
    suspend fun refresh(): TrailsRefresh {
        val recordingId = recorder.recording.value?.navigatorTrekId
        val pending = try {
            navigatorDao.getAllNavigatorTreks().filter { it.trekId == TRAIL_TREK_ID && it.id != recordingId }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        pending.forEach { trek -> dao.merge(trek.id, trek.points.orEmpty().map(TrailPoint::from)) }

        if (!network.isOnline()) return TrailsRefresh.OFFLINE
        return try {
            // An unsent trail goes up first, so the server's list has it.
            if (pending.isNotEmpty()) trekRepository.syncNavigatorTrek()
            val token = authRepository.getIdToken() ?: return TrailsRefresh.FAILED
            val list = fetchList(token) ?: return TrailsRefresh.FAILED
            for (item in list) {
                if (item.points == 0) continue
                val local = dao.summary(item.id)
                when {
                    local != null && item.points <= local.serverPoints -> Unit
                    // Recorded on this phone: the server has what is here.
                    local != null && local.pointCount >= item.points -> dao.setServerPoints(item.id, item.points)
                    else -> {
                        val line = fetchLine(token, item.id) ?: continue
                        dao.merge(item.id, line.points, serverPoints = item.points)
                    }
                }
            }
            TrailsRefresh.UPDATED
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            println("RecordedTrailRepository: refresh failed: ${e.message}")
            TrailsRefresh.FAILED
        }
    }

    private suspend fun fetchList(token: String): List<TrailSummaryDto>? {
        val response = apiClient.get("${apiConfig.baseUrl}/api/navigator-trek/trails") { auth(token) }
        if (response.status.value != 200) return null
        return response.body<VResponse<List<TrailSummaryDto>>>().data
    }

    private suspend fun fetchLine(token: String, id: String): TrailLineDto? {
        val response = apiClient.get(
            "${apiConfig.baseUrl}/api/navigator-trek/trails/${id.encodeURLPathPart()}"
        ) { auth(token) }
        if (response.status.value != 200) return null
        return response.body<VResponse<TrailLineDto>>().data
    }

    private fun io.ktor.client.request.HttpRequestBuilder.auth(token: String) {
        headers {
            append(HttpHeaders.Accept, ContentType.Application.Json.toString())
            // The user's own login: the server lists only the caller's trails.
            append(HttpHeaders.Authorization, "Bearer $token")
        }
    }
}
