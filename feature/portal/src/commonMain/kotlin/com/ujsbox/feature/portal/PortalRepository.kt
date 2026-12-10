package com.ujsbox.feature.portal

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.storage.*
import com.ujsbox.schoolauth.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

data class PortalServiceEntry(val serviceId: String, val title: String, val subtitle: String, val targetUrl: String = "")
data class PortalLaunchPlan(val serviceId: String, val title: String, val resolvedUrl: String, val viaWebVpn: Boolean,
    val syncedCookies: List<SyncedWebCookie>) {
    override fun toString() = "PortalLaunchPlan(serviceId=$serviceId, viaWebVpn=$viaWebVpn)"
}
private val curated = listOf(
    PortalServiceEntry("ehall", "网上办事大厅", "校内办事与申请", "https://ehall.ujs.edu.cn/"),
    PortalServiceEntry("jwc", "本科教务门户", "教务通知与教学信息", "https://jwc.ujs.edu.cn/"),
    PortalServiceEntry("lib", "江苏大学图书馆", "馆藏与读者服务", "https://lib.ujs.edu.cn/"),
    PortalServiceEntry("card", "校园卡服务", "校园卡业务", "https://card.ujs.edu.cn/"),
    PortalServiceEntry("cas", "统一身份认证中心", "学校账户与认证", "https://pass.ujs.edu.cn/cas/login"),
)
interface PortalRepository {
    val catalog: List<PortalServiceEntry>
    val launchContext: Flow<PortalSessionContext>
    suspend fun refresh(ignoreVpnConflict: Boolean = false): List<PortalServiceEntry>
    suspend fun open(serviceId: String, ignoreVpnConflict: Boolean = false): PortalLaunchPlan
}
data class PortalSessionContext(val scope: String?, val mode: CampusNetworkMode, val session: CampusAuthSessionState)

class DefaultPortalRepository(private val client: CampusSessionClient, private val cache: NamespacedCacheStore) : PortalRepository {
    override val catalog get() = curated.toList()
    override val launchContext get() = combine(client.cacheScope, client.networkMode, client.sessionState, ::PortalSessionContext)
    private fun context() = PortalSessionContext(client.cacheScope.value, client.networkMode.value, client.sessionState.value)
    override suspend fun refresh(ignoreVpnConflict: Boolean): List<PortalServiceEntry> = withContext(Dispatchers.Default) {
        val lastService = cache.read(StorageNamespace.PORTAL, "lastService.v1")
        val probe = curated.firstOrNull { it.serviceId == lastService } ?: curated.first()
        checkReachable(probe, ignoreVpnConflict)
        catalog
    }
    private suspend fun checkReachable(entry: PortalServiceEntry, ignore: Boolean): CampusResponse {
        val response = client.get(entry.targetUrl, ignore)
        if (response.statusCode !in 200..299) throw CampusFailure(DomainError.HttpFailure(response.statusCode, "校园门户暂不可用"))
        return response
    }
    override suspend fun open(serviceId: String, ignoreVpnConflict: Boolean): PortalLaunchPlan = withContext(Dispatchers.Default) {
        val entry = curated.singleOrNull { it.serviceId == serviceId } ?: throw CampusFailure(DomainError.ParseFailure("未知的校园服务"))
        val start = context()
        val response = checkReachable(entry, ignoreVpnConflict)
        // In AUTO the executor may have fallen back. Use its initial routed URL, never a CAS redirect containing a ticket.
        val target = response.requestUrl
        val cookies = client.exportCookiesForUrl(target)
        if (context() != start) throw CampusFailure(DomainError.AuthExpired("会话已变更，请重新打开服务"))
        cache.write(StorageNamespace.PORTAL, "lastService.v1", entry.serviceId)
        PortalLaunchPlan(entry.serviceId, entry.title, target, response.viaWebVpn, cookies)
    }
}
