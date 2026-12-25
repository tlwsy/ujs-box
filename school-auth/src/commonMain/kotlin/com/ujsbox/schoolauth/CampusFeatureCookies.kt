package com.ujsbox.schoolauth

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.SecureCookiesStorage
import com.ujsbox.core.storage.StorageNamespace
import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.http.Cookie
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A feature can read matching SSO cookies, but can never write into the school's jar.
 * Keep even server-persistent application cookies in memory, including on the VPN origin.
 * One lease covers a complete redirect chain, including the cookie plugin's response hooks.
 */
class CampusFeatureCookies(
    private val parent: SecureCookiesStorage,
    internal val namespace: StorageNamespace,
    private val auth: CampusAuthRepository,
) : CookiesStorage {
    init {
        require(parent.storageNamespace == StorageNamespace.SCHOOL_AUTH)
        require(namespace in setOf(StorageNamespace.MAIL, StorageNamespace.VOLUNTEER, StorageNamespace.CARD))
    }
    private val local = SecureCookiesStorage(null, namespace)
    // Only the HTTPS mailbox can read or write this jar. Keep the original domain in
    // the key so a parent-domain deletion cannot erase a same-name host cookie.
    private val mailbox = if (namespace == StorageNamespace.MAIL)
        SecureCookiesStorage(null, namespace, sharedCookieDomains = setOf("ujs.edu.cn")) else null
    private fun jar(url: Url) = if (mailbox != null && url.host == "mail.ujs.edu.cn" &&
        url.protocol == URLProtocol.HTTPS && url.port == 443) mailbox else local
    private val lock = Mutex()
    private var owner: Pair<String?, CampusNetworkMode>? = null
    private fun context() = auth.privateCacheScope.value to auth.networkMode.value
    private fun checkOwner() {
        if (owner != context() || owner?.first == null || auth.state.value != CampusAuthSessionState.Authenticated)
            throw CampusFailure(DomainError.AuthExpired("校园账号已变更，请重新登录"))
    }
    internal suspend fun <T> lease(block: suspend () -> T): T {
        val start = context()
        return lock.withLock {
            if (owner != start) reset()
            owner = start
            checkOwner()
            try { block().also { checkOwner() } }
            finally { if (owner != context() || auth.state.value != CampusAuthSessionState.Authenticated) reset() }
        }
    }
    /** Keep a one-hop authenticated card request and its cookie callbacks under the same owner. */
    @OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)
    @kotlin.native.HiddenFromObjC
    suspend fun <T> withCardLease(expectedScope: String, request: suspend () -> T): T {
        require(namespace == StorageNamespace.CARD)
        return lease {
            if (owner?.first != expectedScope) throw CampusFailure(DomainError.AuthExpired("校园账号已变更"))
            request()
        }
    }
    private suspend fun reset() {
        owner = null
        local.clear()
        mailbox?.clear()
    }
    suspend fun invalidate() = lock.withLock { reset() }
    override suspend fun get(requestUrl: Url): List<Cookie> {
        if (owner == null) return emptyList()
        checkOwner()
        val app = jar(requestUrl).get(requestUrl)
        val shared = when (requestUrl.host) {
            "pass.ujs.edu.cn", "webvpn.ujs.edu.cn" -> parent.get(requestUrl)
            "ehall.ujs.edu.cn" -> if (namespace == StorageNamespace.VOLUNTEER) parent.get(requestUrl) else emptyList()
            else -> emptyList()
        }
        checkOwner()
        return app + shared.filterNot { base -> app.any { it.name == base.name } }
    }
    override suspend fun addCookie(requestUrl: Url, cookie: Cookie) {
        checkOwner()
        val target = jar(requestUrl)
        target.addCookie(requestUrl, if (target === mailbox) cookie.copy(secure = true) else cookie)
    }
    override fun close() {
        local.close()
        mailbox?.close()
    }
}
