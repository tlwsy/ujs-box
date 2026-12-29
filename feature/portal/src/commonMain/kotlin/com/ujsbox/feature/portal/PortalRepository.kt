package com.ujsbox.feature.portal

import com.ujsbox.core.common.*
import io.ktor.http.Url
import com.ujsbox.core.storage.*
import com.ujsbox.schoolauth.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class PortalServiceEntry(val serviceId: String, val title: String, val subtitle: String, val targetUrl: String = "")
data class PortalLaunchPlan(val serviceId: String, val title: String, val resolvedUrl: String, val viaWebVpn: Boolean,
    val syncedCookies: List<SyncedWebCookie>) {
    override fun toString() = "PortalLaunchPlan(serviceId=$serviceId, viaWebVpn=$viaWebVpn)"
}
internal val curated = listOf(
    PortalServiceEntry("jwxt", "本科教务系统", "课表、成绩、选课与考试（免密跳转）", "http://jwxt.ujs.edu.cn/sso/jziotlogin"),
    PortalServiceEntry("ehall", "网上办事大厅", "校内办事与申请", "https://ehall.ujs.edu.cn/"),
    PortalServiceEntry("jwc", "本科教务处官网", "教务通知与教学公告（公开页）", "https://jwc.ujs.edu.cn/"),
    PortalServiceEntry("lib", "江苏大学图书馆", "馆藏查询与读者服务", "https://lib.ujs.edu.cn/"),
    PortalServiceEntry("cas", "统一身份认证中心", "学校账户与认证管理", "https://pass.ujs.edu.cn/cas/login"),
)
interface PortalRepository {
    val catalog: List<PortalServiceEntry>
    val launchContext: Flow<PortalSessionContext>
    suspend fun refresh(ignoreVpnConflict: Boolean = false): List<PortalServiceEntry>
    suspend fun open(serviceId: String, ignoreVpnConflict: Boolean = false): PortalLaunchPlan
}
data class PortalSessionContext(val scope: String?, val mode: CampusNetworkMode, val session: CampusAuthSessionState)

class DefaultPortalRepository(private val client: CampusSessionClient, private val cache: NamespacedCacheStore,
    private val diagnostics: DiagnosticLogStore? = null) : PortalRepository {
    override val catalog get() = curated.toList()
    override val launchContext get() = combine(client.cacheScope, client.networkMode, client.sessionState, ::PortalSessionContext)
    private suspend fun context() = PortalSessionContext(client.cacheScope.first(), client.networkMode.value, client.sessionState.value)
    override suspend fun refresh(ignoreVpnConflict: Boolean): List<PortalServiceEntry> = withContext(Dispatchers.Default) {
        val lastService = cache.read(StorageNamespace.PORTAL, "lastService.v1")
        val probe = curated.firstOrNull { it.serviceId == lastService } ?: curated.first()
        checkReachable(probe, ignoreVpnConflict)
        catalog
    }
    private suspend fun checkReachable(entry: PortalServiceEntry, ignore: Boolean, start: PortalSessionContext? = null): CampusResponse {
        val scope = start?.scope?.takeIf { start.session == CampusAuthSessionState.Authenticated }
        // The public eHall shell may return 200 even when its own login has expired. CAS's service
        // redirect establishes the eHall session before we hand the browser its scoped cookies.
        if (scope != null && entry.serviceId == "ehall") client.revalidateSession(scope, start.mode, ignore)
        var response = client.get(entry.targetUrl, ignore)
        if (scope != null && entry.serviceId == "jwxt" && response.needsAuthentication) {
            client.revalidateSession(scope, start.mode, ignore)
            response = client.get(entry.targetUrl, ignore)
        }
        if (response.statusCode !in 200..299) throw CampusFailure(DomainError.HttpFailure(response.statusCode, "校园门户暂不可用"))
        return response
    }
    override suspend fun open(serviceId: String, ignoreVpnConflict: Boolean): PortalLaunchPlan = withContext(Dispatchers.Default) {
        val entry = curated.singleOrNull { it.serviceId == serviceId } ?: throw CampusFailure(DomainError.ParseFailure("未知的校园服务"))
        val start = context()
        val response = checkReachable(entry, ignoreVpnConflict, start)
        // resolveTargetUrl validates the final address. Keep the actual route chosen by AUTO.
        val landing = response.finalUrl
        val parsed = runCatching { Url(landing) }.getOrNull()
        val target = if (!response.requiresLogin && parsed != null &&
            parsed.parameters.names().none { it.equals("ticket", true) } && !landing.contains("ticket=", true) &&
            runCatching { client.resolveTargetUrl(landing) }.isSuccess) landing else response.requestUrl
        val origins = if (response.viaWebVpn) listOf(target, "https://webvpn.ujs.edu.cn/")
            else listOf(target, "https://pass.ujs.edu.cn/cas/login", "https://pass.ujs.edu.cn/")
        val cookies = origins.distinct().flatMap { client.exportCookiesForUrl(it) }
            .distinctBy { Triple(it.domain.lowercase(), it.path, it.name) }
        val current = context()
        if (current != start) throw CampusFailure(DomainError.AuthExpired(if (current.session == CampusAuthSessionState.Expired)
            CAMPUS_SESSION_EXPIRED_NOTICE else "会话已变更，请重新打开服务"))
        cache.write(StorageNamespace.PORTAL, "lastService.v1", entry.serviceId)
        diagnostics?.record("Portal", "service=${entry.serviceId} target=${sanitizeUrlForLog(target)} viaWebVpn=${response.viaWebVpn} grants=${cookies.size} domains=${cookies.map { it.domain }.distinct().joinToString()}")
        PortalLaunchPlan(entry.serviceId, entry.title, target, response.viaWebVpn, cookies)
    }
}
