package com.via.himalaya.data.repository

import com.via.himalaya.domain.DownloadGate
import com.via.himalaya.data.local.FileDownloader
import com.via.himalaya.data.local.NavigatorDao
import com.via.himalaya.data.local.TrekDao
import com.via.himalaya.data.models.NavigatorTrek
import com.via.himalaya.data.models.Point
import com.via.himalaya.data.models.TrailPoint
import com.via.himalaya.data.models.TrekDetail
import com.via.himalaya.data.remote.ApiConfig
import com.via.himalaya.data.remote.HttpClientFactory
import com.via.himalaya.domain.TRAIL_TREK_ID
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.callContext
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.InternalAPI
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.long
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The hike upload: chunked, deleted from the phone once every chunk is in, kept
 * when any chunk fails, and never losing points recorded while it syncs.
 */
class NavigatorSyncTest {

    private class FakeNavigatorDao : NavigatorDao {
        val rows = linkedMapOf<String, NavigatorTrek>()
        override suspend fun insertTrek(trek: NavigatorTrek) { rows[trek.id] = trek }
        override suspend fun getAllNavigatorTreks() = rows.values.toList()
        override suspend fun getNavigatorTrekById(id: String) = rows[id]
        override suspend fun deleteTrek(id: String) { rows.remove(id) }
    }

    private object NoTrekDao : TrekDao {
        override suspend fun insert(trek: TrekDetail) = Unit
        override suspend fun getTrek(id: String): TrekDetail? = null
        override suspend fun getTreks(): List<TrekDetail>? = null
        override suspend fun deleteTrek(id: String) = Unit
    }

    private object NoFiles : FileDownloader {
        override suspend fun writeFile(fileName: String, content: String) = false
        override suspend fun readFile(fileName: String): String? = null
        override fun fileExists(fileName: String) = false
        override fun deleteFile(fileName: String) = false
    }

    @OptIn(InternalAPI::class)
    private class FakeEngine(val respond: suspend (Int) -> HttpStatusCode) : HttpClientEngineBase("fake") {
        override val config = HttpClientEngineConfig()
        override val supportedCapabilities = setOf(HttpTimeoutCapability)
        val bodies = mutableListOf<String>()

        override suspend fun execute(data: HttpRequestData): HttpResponseData {
            bodies += (data.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val status = respond(bodies.size)
            return HttpResponseData(
                statusCode = status,
                requestTime = GMTDate(),
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                version = HttpProtocolVersion.HTTP_1_1,
                body = ByteReadChannel("""{"success":${status.value == 201}}"""),
                callContext = callContext()
            )
        }
    }

    private val dao = FakeNavigatorDao()

    private fun repository(engine: FakeEngine) = TrekRepositoryImpl(
        apiClient = HttpClientFactory.create(engine),
        trekDao = NoTrekDao,
        navigatorDao = dao,
        fileDownloader = NoFiles,
        offlineMapManager = null,
        apiConfig = ApiConfig(baseUrl = "https://example.test", apiKey = "key"),
        downloadGate = DownloadGate(),
        recordedTrailDao = trails,
    )

    private val trails = RecordedTrailKeepTest.FakeRecordedTrailDao()

    private fun hike(id: String, points: Int) = NavigatorTrek(
        id = id, user = "u", trekId = "t",
        points = List(points) { Point(lat = 30.0, lon = 79.0, timestamp = 1_000L + it) }
    )

    private fun timestamps(body: String) = Json.parseToJsonElement(body).jsonObject
        .getValue("points").jsonArray.map { it.jsonObject.getValue("timestamp").jsonPrimitive.long }

    @Test
    fun `a trail's points come from the recording and from My trails, once each`() = runBlocking {
        fun point(t: Long) = Point(lat = 30.0, lon = 79.0, timestamp = t)
        trails.merge("a", listOf(1L, 2L, 3L).map { TrailPoint.from(point(it)) })    // uploaded mid-recording
        dao.rows["a"] = NavigatorTrek(id = "a", user = "u", trekId = "recorded", points = listOf(3L, 4L, 5L).map(::point))
        dao.rows["b"] = hike("b", 3)
        val repository = repository(FakeEngine { HttpStatusCode.Created })
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), repository.recordedTrailPoints("a").map { it.t })
        assertEquals(emptyList(), repository.recordedTrailPoints("none"))
    }

    @Test
    fun `a long hike goes up in chunks and then leaves the phone`() = runBlocking {
        dao.rows["a"] = hike("a", 1_234)
        val engine = FakeEngine { HttpStatusCode.Created }
        repository(engine).syncNavigatorTrek()

        assertEquals(listOf(500, 500, 234), engine.bodies.map { timestamps(it).size })
        // every point exactly once, in order
        assertEquals((0L until 1_234L).map { 1_000L + it }, engine.bodies.flatMap(::timestamps))
        assertNull(dao.rows["a"])
    }

    @Test
    fun `a failed chunk keeps the hike for the next sync`() = runBlocking {
        dao.rows["a"] = hike("a", 1_234)
        val engine = FakeEngine { n -> if (n == 2) HttpStatusCode.InternalServerError else HttpStatusCode.Created }
        repository(engine).syncNavigatorTrek()

        assertEquals(2, engine.bodies.size)          // stops at the failed chunk
        assertEquals(1_234, dao.rows["a"]?.points?.size)
    }

    @Test
    fun `a hike with no points still goes up once`() = runBlocking {
        dao.rows["a"] = hike("a", 0)
        val engine = FakeEngine { HttpStatusCode.Created }
        repository(engine).syncNavigatorTrek()

        assertEquals(1, engine.bodies.size)
        assertNull(dao.rows["a"])
    }

    @Test
    fun `points recorded during the upload keep the hike`() = runBlocking {
        dao.rows["a"] = hike("a", 10)
        val engine = FakeEngine {
            // the trek screen writes more fixes while the request is out
            dao.appendPoints(hike("a", 0), listOf(Point(lat = 30.0, lon = 79.0, timestamp = 9_999L)))
            HttpStatusCode.Created
        }
        repository(engine).syncNavigatorTrek()

        assertEquals(11, assertNotNull(dao.rows["a"]).points?.size)
    }

    @Test
    fun `points written after the hike left the phone start it again`() = runBlocking {
        dao.appendPoints(hike("a", 0), listOf(Point(lat = 30.0, lon = 79.0, timestamp = 5L)))
        val row = assertNotNull(dao.rows["a"])
        assertEquals("u", row.user)
        assertEquals(listOf(5L), row.points?.map { it.timestamp })
    }

    @Test
    fun `an uploaded trail stays in My trails, a hike does not`() = runBlocking {
        dao.rows["t"] = hike("t", 30).copy(trekId = TRAIL_TREK_ID)
        dao.rows["h"] = hike("h", 30)
        repository(FakeEngine { HttpStatusCode.Created }).syncNavigatorTrek()

        assertNull(dao.rows["t"])                       // the recording goes, as a hike's does
        assertEquals(30, trails.rows.value["t"]?.pointCount)
        assertNull(trails.rows.value["h"])
    }

    @Test
    fun `a failed trail upload is not kept yet`() = runBlocking {
        dao.rows["t"] = hike("t", 30).copy(trekId = TRAIL_TREK_ID)
        repository(FakeEngine { HttpStatusCode.InternalServerError }).syncNavigatorTrek()

        assertEquals(30, dao.rows["t"]?.points?.size)
        assertNull(trails.rows.value["t"])
    }
}
