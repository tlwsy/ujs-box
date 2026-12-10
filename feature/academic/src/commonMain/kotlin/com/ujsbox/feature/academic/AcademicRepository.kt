package com.ujsbox.feature.academic

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.storage.*
import com.ujsbox.schoolauth.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.time.Clock

private const val ZF_ROOT = "https://xk.ujs.edu.cn/jwglxt/"
data class AcademicEndpointsConfig(
    val timetableUrl: String = "${ZF_ROOT}kbcx/kbcx_cxXsgrkb.html?doType=query&gnmkdm=N253508",
    val gradesUrl: String = "${ZF_ROOT}cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005",
    val examsUrl: String = "${ZF_ROOT}kwgl/kwgl_cxXsksxx.html?doType=query&gnmkdm=N358105",
)

interface AcademicRepository {
    val cacheScope: StateFlow<String?>
    suspend fun cached(term: AcademicTerm): AcademicSnapshot?
    suspend fun refresh(term: AcademicTerm, ignoreVpnConflict: Boolean = false): AcademicSnapshot
}

class DefaultAcademicRepository(private val client: CampusSessionClient, private val cache: NamespacedCacheStore,
    private val endpoints: AcademicEndpointsConfig = AcademicEndpointsConfig()) : AcademicRepository {
    override val cacheScope get() = client.cacheScope
    private fun key(scope: String, term: AcademicTerm) = "snapshot.v1.$scope.${term.academicYear}.${term.semesterCode}"

    override suspend fun cached(term: AcademicTerm): AcademicSnapshot? = withContext(Dispatchers.Default) {
        val scope = cacheScope.value ?: return@withContext null
        cache.read(StorageNamespace.ACADEMIC, key(scope, term))?.let {
            try { Json.decodeFromString<AcademicSnapshot>(it).takeIf { entry -> entry.term == term && cacheScope.value == scope } }
            catch (_: SerializationException) { throw CampusFailure(DomainError.ParseFailure("无法读取教务缓存")) }
        }
    }
    override suspend fun refresh(term: AcademicTerm, ignoreVpnConflict: Boolean): AcademicSnapshot = withContext(Dispatchers.Default) {
        val scope = cacheScope.value ?: expired()
        suspend fun fetch(url: String, params: Map<String, String>): String {
            if (cacheScope.value != scope) expired()
            val response = client.postForm(url, params, ignoreVpnConflict)
            if (response.requiresLogin || response.statusCode == 401 || cacheScope.value != scope) expired()
            if (response.statusCode !in 200..299) throw CampusFailure(DomainError.HttpFailure(response.statusCode, "教务服务暂不可用"))
            return response.body
        }
        suspend fun <T> pages(url: String, parse: (String, String) -> List<T>): List<T> {
            val first = fetch(url, ZfAcademicParser.pageQuery(term, 1))
            return buildList {
                addAll(parse(first, term.displayLabel))
                for (page in 2..ZfAcademicParser.pageCount(first)) {
                    addAll(parse(fetch(url, ZfAcademicParser.pageQuery(term, page)), term.displayLabel))
                }
            }
        }
        val snapshot = AcademicSnapshot(term, ZfAcademicParser.parseTimetable(fetch(endpoints.timetableUrl, ZfAcademicParser.query(term))),
            pages(endpoints.gradesUrl, ZfAcademicParser::parseGrades), pages(endpoints.examsUrl, ZfAcademicParser::parseExams),
            Clock.System.now().toEpochMilliseconds())
        if (cacheScope.value != scope) expired()
        cache.write(StorageNamespace.ACADEMIC, key(scope, term), Json.encodeToString(snapshot))
        snapshot
    }
    private fun expired(): Nothing = throw CampusFailure(DomainError.AuthExpired("请重新登录统一身份认证"))
}
