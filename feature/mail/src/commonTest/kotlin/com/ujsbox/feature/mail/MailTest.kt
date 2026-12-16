package com.ujsbox.feature.mail

import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.storage.InMemorySecureStorage
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.schoolauth.*
import io.ktor.http.Url
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.*

private class MailFake : CampusSessionClient {
    override val cacheScope = MutableStateFlow<String?>("scope-a")
    override val sessionState = MutableStateFlow<CampusAuthSessionState>(CampusAuthSessionState.Authenticated)
    override val networkMode = MutableStateFlow(CampusNetworkMode.CAMPUS_DIRECT)
    override val offlineAccess = MutableStateFlow(false)
    var conflict = false
    var switchDuringWrite = false
    var expired = false
    var offline = false
    var validations = 0
    var reject = false
    var negativeAcknowledgement = false
    var searchGate: CompletableDeferred<Unit>? = null
    var grants = 0
    var posts = 0
    var search: String? = null
    override suspend fun revalidateSession(expectedScope: String, expectedMode: CampusNetworkMode, ignoreVpnConflict: Boolean) {
        validations++
    }
    override suspend fun get(campusUrl: String, ignoreVpnConflict: Boolean): CampusResponse {
        if (conflict && !ignoreVpnConflict) throw CampusFailure(DomainError.VpnConflict("模拟网络冲突", true))
        if (offline) throw CampusFailure(DomainError.NetworkUnavailable)
        val url = Url(campusUrl)
        if (url.host == "pass.ujs.edu.cn") {
            grants++
            return CampusResponse(200, "https://mail.ujs.edu.cn/cgi-bin/frame_html?sid=synthetic-$grants", "", false)
        }
        assertEquals("json", url.parameters["f"])
        assertEquals("synthetic-$grants", url.parameters["sid"])
        val page = url.parameters["page"]
        val body = when {
            expired -> """{"RetCode":-1}"""
            url.encodedPath.endsWith("folderlist") -> """{"alias":[{"DATA":"fixture"}],"folders":[{"totalnew":[{"DATA":1}],"sysfolders":[{"folder":[{"id":1,"DATA":"收件箱","unread":1,"total":2}]}]}]}"""
            url.encodedPath.endsWith("readmail") -> """{"mail":[{"content":[{"DATA":"<b>body-only</b>"}]}]}"""
            else -> {
                search = url.parameters["subject"]
                if (search != null) searchGate?.await()
                """{"mails":[{"items":[{"item":[{"id":"item$page","folderid":1,"unread":true,"subject":[{"DATA":"fixture"}]}]}],"nextpage":1}]}"""
            }
        }
        return CampusResponse(200, campusUrl, body, false)
    }
    override suspend fun postForm(campusUrl: String, formParams: Map<String, String>, ignoreVpnConflict: Boolean): CampusResponse {
        posts++
        assertEquals("synthetic-$grants", formParams["sid"])
        if (switchDuringWrite) cacheScope.value = null
        if (reject) throw CampusFailure(DomainError.Timeout)
        if (negativeAcknowledgement) return CampusResponse(200, campusUrl, """{"RetCode":-1}""", false)
        return CampusResponse(200, campusUrl, """{"RetCode":0}""", false)
    }
    override fun resolveTargetUrl(campusUrl: String) = campusUrl
    override suspend fun exportCookiesForUrl(targetUrl: String) = emptyList<SyncedWebCookie>()
    fun vm(storage: InMemorySecureStorage) = MailViewModel(DefaultMailRepository(this, storage), Dispatchers.Unconfined, Dispatchers.Unconfined)
}

class MailTest {
    @Test fun delayedSearchCannotReplaceTheInboxAfterClearingTheQuery() {
        val fake = MailFake()
        val vm = fake.vm(InMemorySecureStorage())
        val gate = CompletableDeferred<Unit>()
        fake.searchGate = gate
        vm.search("old")
        vm.submitSearch()
        assertTrue(vm.state.value.refreshing)
        vm.search("")
        gate.complete(Unit)
        assertFalse(vm.state.value.refreshing)
        assertEquals("", vm.state.value.remoteQuery)
        assertEquals(1, vm.state.value.visibleMessages.size)
        vm.viewModelScope.cancel()
    }

    @Test fun ambiguousDeleteAcknowledgementCannotTriggerAnotherWrite() {
        val fake = MailFake().apply { negativeAcknowledgement = true }
        val vm = fake.vm(InMemorySecureStorage())
        vm.deleteMessage("item0")
        assertEquals(1, fake.posts)
        assertEquals(1, vm.state.value.messages.size)
        assertTrue(vm.state.value.feedback.isNotBlank())
        vm.refresh(false)
        assertEquals(1, fake.posts)
        assertEquals(2, fake.grants)
        vm.viewModelScope.cancel()
    }

    @Test fun previewIsIsolatedAndNeverProvidesAWebLaunch() {
        val preview = MailPreview(Dispatchers.Unconfined)
        try {
            val vm = preview.viewModel
            val original = vm.state.value.messages
            val mail = original.first()
            vm.openMessage(mail.mailId)
            assertFalse(assertNotNull(vm.state.value.detail).envelope.isUnread)
            vm.openWebmail(true)
            assertNull(vm.webmailPlan.value)
            assertIs<DomainError.Unknown>(vm.state.value.error)
            vm.deleteMessage(mail.mailId)
            vm.refresh(false)
            assertEquals(original.drop(1), vm.state.value.messages)
            preview.select(MailPreset.EMPTY)
            assertTrue(vm.state.value.messages.isEmpty())
            preview.select(MailPreset.LOADING)
            assertTrue(vm.state.value.loading)
            preview.select(MailPreset.OFFLINE)
            assertTrue(vm.state.value.fromCache)
            preview.select(MailPreset.ERROR)
            assertEquals(DomainError.NetworkUnavailable, vm.state.value.error)
            preview.select(MailPreset.VPN_CONFLICT)
            assertIs<DomainError.VpnConflict>(vm.state.value.error)
            vm.refresh(true)
            assertEquals(original, vm.state.value.messages)
        } finally { preview.close() }
    }

    @Test fun logoutDuringWriteCannotPublishOldAccountOrReplayTheAction() {
        val storage = InMemorySecureStorage()
        val fake = MailFake().apply { switchDuringWrite = true }
        val vm = fake.vm(storage)
        vm.toggleStar("item0")
        assertEquals(1, fake.posts)
        assertEquals(0, fake.validations)
        assertNull(vm.webmailPlan.value)
        assertFalse(vm.headline.value.available)
        assertTrue(vm.state.value.messages.isEmpty())
        assertNull(storage.read(StorageNamespace.MAIL, "inbox.v1"))
        vm.viewModelScope.cancel()
    }
    @Test fun vpnOverrideIsOneIntentAndRefreshKeepsOpenDetail() {
        val fake = MailFake().apply { conflict = true }
        val vm = fake.vm(InMemorySecureStorage())
        assertIs<DomainError.VpnConflict>(vm.state.value.error)
        vm.retryHeadlineIgnoringVpn()
        assertNull(vm.state.value.error)
        vm.refreshHeadline()
        assertIs<DomainError.VpnConflict>(vm.state.value.error)
        vm.refresh(true)
        assertNull(vm.state.value.error)
        fake.conflict = false
        vm.openMessage("item0")
        val detail = assertNotNull(vm.state.value.detail)
        vm.refreshHeadline()
        assertSame(detail, vm.state.value.detail)
        vm.viewModelScope.cancel()
    }
    @Test fun offlineAccessRequiresVerifiedLocalScopeAndClearsOnSignOut() {
        val storage = InMemorySecureStorage()
        val fake = MailFake()
        fake.vm(storage).viewModelScope.cancel()
        fake.offline = true
        fake.sessionState.value = CampusAuthSessionState.SignedOut
        val vm = fake.vm(storage)
        assertTrue(vm.state.value.messages.isEmpty())
        fake.offlineAccess.value = true
        assertTrue(vm.state.value.fromCache)
        assertEquals(1, vm.state.value.messages.size)
        assertFalse(vm.state.value.refreshing)
        fake.cacheScope.value = null
        assertFalse(vm.headline.value.available)
        assertTrue(vm.state.value.messages.isEmpty())
        assertNull(storage.read(StorageNamespace.MAIL, "inbox.v1"))
        vm.viewModelScope.cancel()
    }

    @Test fun landingRequiresExactOriginAndUniqueGrant() {
        val base = "http://mail.ujs.edu.cn/cgi-bin/frame_html?sid=synthetic"
        val url = MailLanding.redirect("<script>window.location.href = '$base&amp;lang=zh'</script>")
        assertEquals("synthetic", MailLanding.session(url))
        assertEquals("synthetic", MailLanding.session(WrdWebVpnUrlRewriter().rewrite(url)))
        assertNull(MailLanding.session("$url&sid=duplicate"))
        assertNull(MailLanding.session(base))
        assertFailsWith<CampusFailure> { MailLanding.redirect("location='${base.replace(".cn/", ".cn.invalid/")}'") }
    }
    @Test fun richTextIsRebuiltWithNoActiveContentOrTracking() {
        val body = MailHtmlSanitizer.sanitize("""<SCRIPT>hidden</SCRIPT><iframe>hidden</iframe><object>hidden</object><embed><img src='https://invalid/'><b onclick=run()>hello</b><a href="javascript:void(0)">x</a><a href='https://example.invalid/'>open</a>""")
        for (bad in listOf("hidden", "script", "onclick", "<img", "<embed", "<object", "<iframe")) assertFalse(body.contains(bad, true))
        assertEquals("1 < 2 and 3 > 2", MailHtmlSanitizer.plainText("1 < 2 and 3 > 2"))
        assertTrue("<b>hello</b>" in body && "https://example.invalid/" in body)
    }
    @Test fun retryIsBoundedAndNoInMemoryGrantOrBodyIsCached() {
        val storage = InMemorySecureStorage()
        val fake = MailFake().apply { expired = true }
        val vm = fake.vm(storage)
        assertIs<DomainError.AuthExpired>(vm.state.value.error)
        assertEquals(1, fake.validations)
        assertEquals(2, fake.grants)
        fake.expired = false
        vm.refresh(false)
        vm.nextPage()
        assertEquals(2, vm.state.value.messages.size)
        assertEquals(-1, vm.state.value.nextPage)
        vm.openMessage("item0")
        assertNotNull(vm.state.value.detail)
        assertEquals(0, vm.headline.value.totalUnread)
        vm.openWebmail(true)
        val plan = assertNotNull(vm.webmailPlan.value)
        assertTrue(plan.permitsDocument(plan.url))
        assertFalse(plan.permitsDocument(plan.url + "&other=1"))
        assertFalse(plan.permits("https://mail.ujs.edu.cn/cgi-bin/readmail"))
        assertFalse(plan.permits("https://mail.ujs.edu.cn.invalid/"))
        val cache = assertNotNull(storage.read(StorageNamespace.MAIL, "inbox.v1"))
        assertFalse("body-only" in cache || "synthetic" in cache || "sid=" in cache)
        fake.offline = true
        fake.cacheScope.value = "scope-b"
        assertNull(vm.webmailPlan.value)
        assertNull(storage.read(StorageNamespace.MAIL, "inbox.v1"))
        assertTrue(vm.state.value.messages.isEmpty())
        vm.viewModelScope.cancel()
    }
    @Test fun searchAndMutationRollbackNeverReplayAmbiguousWrites() {
        val fake = MailFake()
        val vm = fake.vm(InMemorySecureStorage())
        vm.search("A&B + 测试")
        assertTrue(vm.state.value.visibleMessages.isEmpty())
        vm.submitSearch()
        assertEquals("A&B + 测试", fake.search)
        assertEquals(1, vm.state.value.visibleMessages.size)
        vm.refreshHeadline()
        assertNull(fake.search)
        assertEquals("A&B + 测试", vm.state.value.remoteQuery)
        fake.reject = true
        for (change in listOf(vm::toggleStar, vm::toggleRead, vm::deleteMessage)) {
            val before = vm.state.value.messages
            change("item0")
            assertEquals(before, vm.state.value.messages)
            assertIs<DomainError.Timeout>(vm.state.value.error)
        }
        assertEquals(3, fake.posts)
        fake.reject = false
        vm.toggleStar("item0")
        assertTrue(vm.state.value.messages.single().isStarred)
        vm.deleteMessage("item0")
        assertTrue(vm.state.value.messages.isEmpty())
        vm.viewModelScope.cancel()
    }
}
