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
    var opaqueAcknowledgement = false
    var readBack: String? = null
    var readBackGate: CompletableDeferred<Unit>? = null
    var readBackConflict = false
    val pages = mutableListOf<String>()
    var searchGate: CompletableDeferred<Unit>? = null
    var grants = 0
    var relativeLanding = false
    var frames = 0
    var posts = 0
    var sendRequests = 0
    val uploads = mutableListOf<String>()
    var uploadError = false
    var sentWithFile = true
    var downloadGate: CompletableDeferred<Unit>? = null
    var downloads = 0
    var includeFile = false
    var sendGate: CompletableDeferred<Unit>? = null
    var sentForm: Map<String, String>? = null
    var sentId = "new"
    var sentTo = "reader@example.invalid"
    var sendPage = """<form action="/cgi-bin/compose_send" method="post"><input name="cattachelist"><textarea name="content__html"></textarea></form>"""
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
            if (relativeLanding) return CampusResponse(200, "https://mail.ujs.edu.cn/cgi-bin/login",
                """<script>var next = "frame_html?sid=synthetic-$grants";</script>""", false)
            return CampusResponse(200, "https://mail.ujs.edu.cn/cgi-bin/frame_html?sid=synthetic-$grants", "", false)
        }
        if (url.encodedPath == "/cgi-bin/frame_html") {
            assertEquals("https://mail.ujs.edu.cn/cgi-bin/frame_html?sid=synthetic-$grants", campusUrl)
            frames++
            return CampusResponse(200, campusUrl, "", false)
        }
        if (url.encodedPath.endsWith("/readtemplate")) {
            assertEquals("compose", url.parameters["t"])
            return CampusResponse(200, campusUrl, sendPage, false)
        }
        assertEquals("json", url.parameters["f"])
        assertEquals("synthetic-$grants", url.parameters["sid"])
        val page = url.parameters["page"]
        val body = when {
            expired -> """{"RetCode":-1}"""
            url.encodedPath.endsWith("folderlist") -> """{"alias":[{"DATA":"fixture"}],"folders":[{"totalnew":[{"DATA":1}],"sysfolders":[{"folder":[{"id":1,"DATA":"收件箱","unread":1,"total":2},{"id":2,"DATA":"已发送","unread":0,"total":1}]}]}]}"""
            url.parameters["folderid"] == "2" -> {
                val id = if (sentForm == null) "old" else sentId
                val subject = sentForm?.get("subject") ?: "fixture"
                """{"mails":[{"items":[{"item":[{"id":"$id","folderid":2,"attach":$sentWithFile,"toaddr":"$sentTo","subject":"$subject"}]}]}]}"""
            }
            url.encodedPath.endsWith("readmail") && includeFile ->
                """{"mail":[{"content":[{"DATA":"example"}],"attachlist":[{"attach":[{"id":"part","name":"file.txt","url":"https://untrusted.invalid/path","size":3}]}]}]}"""
            url.encodedPath.endsWith("readmail") -> """{"mail":[{"fromaddr":"reader@example.invalid","content":[{"DATA":"<b>body-only</b>"}]}]}"""
            else -> {
                search = url.parameters["subject"]
                pages += page.orEmpty()
                if (search != null) searchGate?.await()
                if (posts > 0) {
                    readBackGate?.await()
                    if (readBackConflict) throw CampusFailure(DomainError.VpnConflict("模拟网络冲突", true))
                }
                val unread = if (posts > 0) readBack ?: "true" else "true"
                """{"mails":[{"items":[{"item":[{"id":"item$page","folderid":1,"unread":$unread,"subject":[{"DATA":"fixture"}]}]}],"nextpage":1}]}"""
            }
        }
        return CampusResponse(200, campusUrl, body, false)
    }
    override suspend fun uploadMailFile(url: String, name: String, bytes: ByteArray, ignore: Boolean): String {
        assertEquals("https://mail.ujs.edu.cn/cgi-bin/upload", url.substringBefore('?'))
        assertEquals("file", Url(url).parameters["mode"])
        assertContentEquals(byteArrayOf(1, 2, 3), bytes)
        uploads += name
        return if (uploadError) "unknown" else "/data/path/part" + uploads.size
    }
    override suspend fun downloadMailFile(url: String, ignore: Boolean): ByteArray {
        assertEquals("https://mail.ujs.edu.cn/cgi-bin/download", url.substringBefore('?'))
        assertEquals("item0", Url(url).parameters["mailid"])
        assertEquals("part", Url(url).parameters["attachid"])
        downloads++
        if (conflict && !ignore) throw CampusFailure(DomainError.VpnConflict("模拟网络冲突", true))
        downloadGate?.await()
        return byteArrayOf(1, 2, 3)
    }
    override suspend fun postMultipart(campusUrl: String, fields: Map<String, String>, ignoreVpnConflict: Boolean): CampusResponse {
        assertEquals("https://mail.ujs.edu.cn/cgi-bin/compose_send", campusUrl)
        assertEquals("synthetic-$grants", fields["sid"])
        sendRequests++
        sentForm = fields
        sendGate?.await()
        if (reject) throw CampusFailure(DomainError.Timeout)
        return CampusResponse(200, campusUrl, "<script>var message='发送成功';</script>", false)
    }
    override suspend fun postForm(campusUrl: String, formParams: Map<String, String>, ignoreVpnConflict: Boolean): CampusResponse {
        posts++
        assertEquals("synthetic-$grants", formParams["sid"])
        if (switchDuringWrite) cacheScope.value = null
        if (reject) throw CampusFailure(DomainError.Timeout)
        if (opaqueAcknowledgement) return CampusResponse(200, campusUrl, "<html>unknown</html>", false)
        if (negativeAcknowledgement) return CampusResponse(200, campusUrl, """{"RetCode":-1}""", false)
        return CampusResponse(200, campusUrl, """{"RetCode":0}""", false)
    }
    override fun resolveTargetUrl(campusUrl: String) = campusUrl
    override suspend fun exportCookiesForUrl(targetUrl: String) = emptyList<SyncedWebCookie>()
    fun vm(storage: InMemorySecureStorage) = MailViewModel(DefaultMailRepository(this, storage), Dispatchers.Unconfined, Dispatchers.Unconfined)
}

class MailTest {
    private fun MailViewModel.prepareLetter(): MailDraft {
        compose(false)
        editRecipient("reader@example.invalid")
        editSubject("fixture")
        editBody("private & <text>\nnext")
        return assertNotNull(state.value.draft)
    }

    @Test fun attachmentConfirmationLocksNamesAndBytesAndRejectsStalePicks() {
        val fake = MailFake()
        val vm = fake.vm(InMemorySecureStorage())
        try {
            val draft = vm.prepareLetter()
            val data = byteArrayOf(1, 2, 3)
            vm.addFile(draft, "报告.pdf", data)
            vm.addFile(draft, "stale.txt", data)
            vm.send(draft, false)
            assertTrue(fake.uploads.isEmpty())
            vm.addFile(assertNotNull(vm.state.value.draft), "two.txt", data)
            data.fill(0)
            val confirmed = assertNotNull(vm.state.value.draft)
            assertContains(confirmed.confirmation, "报告.pdf")
            assertFalse(confirmed.files.toString().contains("报告"))
            vm.send(confirmed, false)
            assertEquals(listOf("报告.pdf", "two.txt"), fake.uploads)
            assertEquals("part1|part2", fake.sentForm?.get("cattachelist"))
            assertNull(vm.state.value.draft)
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun failedUploadStopsSubmissionAndAbsentSentAttachmentNeverConfirms() {
        val fake = MailFake().apply { uploadError = true }
        val vm = fake.vm(InMemorySecureStorage())
        try {
            vm.addFile(vm.prepareLetter(), "file.txt", byteArrayOf(1, 2, 3))
            vm.send(assertNotNull(vm.state.value.draft), false)
            assertEquals(0, fake.sendRequests)
            val rejected = assertNotNull(vm.state.value.draft)
            assertIs<DomainError.ParseFailure>(rejected.error)
            fake.uploadError = false
            fake.sentWithFile = false
            vm.send(rejected, false)
            val locked = assertNotNull(vm.state.value.draft)
            assertTrue(locked.unconfirmed)
            vm.removeFile(locked.files.single())
            vm.send(locked, false)
            assertSame(locked, vm.state.value.draft)
            assertEquals(1, fake.sendRequests)
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun filenamesLimitsAndUploadReceiptsFailClosed() {
        val draft = MailDraft()
        assertTrue(draft.attach("x", byteArrayOf()).files.isEmpty())
        for (name in listOf(".hidden", "a/b", "a\\b", "a\r\nb", "a\u202eb", " ", "a\"b", "../x")) {
            assertTrue(draft.attach(name, byteArrayOf(1)).files.isEmpty())
        }
        val full = (1..5).fold(draft) { d, n -> d.attach("$n.txt", byteArrayOf(1)) }
        assertEquals(5, full.attach("extra", byteArrayOf(1)).files.size)
        assertEquals(MAX_TOTAL - 5, full.remainingBytes)
        assertEquals(1, draft.attach("a", byteArrayOf(1)).attach("A", byteArrayOf(2)).files.size)
        assertTrue(draft.attach("large", ByteArray(MAX_TOTAL + 1)).files.isEmpty())
        assertEquals("a-1", MailUpload.parse("""({"filename":"/data/a-1"})"""))
        for (bad in listOf("/data/a|b", "/data/..", "<html>login</html>", "/data/bad\nkey",
            """{"filename":"/data/a","filename":"/data/b"}""")) {
            assertFailsWith<CampusFailure> { MailUpload.parse(bad) }
        }
    }

    @Test fun downloadRequiresCurrentDetailAndNeverFollowsMessageUrls() {
        val fake = MailFake().apply { includeFile = true }
        val vm = fake.vm(InMemorySecureStorage())
        try {
            vm.openMessage("item0")
            val part = assertNotNull(vm.state.value.detail).attachments.single()
            vm.downloadFile(MailAttachment(part.name, "", "part"))
            assertEquals(0, fake.downloads)
            fake.conflict = true
            vm.downloadFile(part)
            assertIs<DomainError.VpnConflict>(vm.state.value.error)
            vm.refresh(true)
            val file = assertNotNull(vm.state.value.download)
            assertContentEquals(byteArrayOf(1, 2, 3), file.copyBytes())
            vm.downloadFile(part)
            assertEquals(2, fake.downloads)
            vm.cancelDownload(file)
            assertNull(vm.state.value.download)
            fake.conflict = false
            fake.downloadGate = CompletableDeferred()
            vm.downloadFile(part)
            assertTrue(vm.state.value.busy)
            vm.closeMessage()
            fake.downloadGate?.complete(Unit)
            assertFalse(vm.state.value.busy)
            assertNull(vm.state.value.download)
            assertNull(vm.state.value.detail)
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun nativeReplyPrefillsOnlyTheSenderAndNeverQuotesOriginalHtml() {
        val fake = MailFake()
        val vm = fake.vm(InMemorySecureStorage())
        try {
            vm.openMessage("item0")
            vm.compose(true)
            val original = assertNotNull(vm.state.value.draft)
            assertEquals("reader@example.invalid", original.recipient)
            assertEquals("Re: fixture", original.subject)
            assertTrue(original.body.isEmpty())
            vm.editBody("private & <text>\nnext")
            val ready = assertNotNull(vm.state.value.draft)
            vm.send(original, false)
            assertEquals(0, fake.sendRequests)
            vm.send(ready, false)
            assertNull(vm.state.value.draft)
            assertNotNull(vm.state.value.detail)
            assertEquals("邮件已发送", vm.state.value.feedback)
            val form = assertNotNull(fake.sentForm)
            assertEquals("reply", form["ReAndFw"])
            assertEquals("item0", form["ReAndFwMailid"])
            assertEquals(ready.recipient, form["to"])
            assertEquals("<div>private &amp; &lt;text&gt;<br>next</div>", form["content__html"])
            assertFalse("cc" in form || "bcc" in form || "body-only" in form.values)
            assertFalse(ready.toString().contains("private"))
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun replyFromSentTargetsSingleRecipientAndDoesNotRepeatPrefix() {
        val mail = MailEnvelope("sent", "2", "Re: old", "", "", "me@example.invalid", "", 0,
            false, false, false, "Reader <reader@example.invalid>")
        val draft = MailDraft.replyTo(mail, sent = true)
        assertEquals("reader@example.invalid", draft.recipient)
        assertEquals("Re: old", draft.subject)
        assertEquals("", MailDraft.replyTo(mail.copy(recipientLabel = "a@example.invalid、b@example.invalid"), true).recipient)
    }

    @Test fun invalidRecipientHeaderAndUntrustedFormNeverDispatch() {
        val fake = MailFake()
        val vm = fake.vm(InMemorySecureStorage())
        try {
            val ready = vm.prepareLetter()
            for (recipient in listOf("a@b.c\r\nBcc:hidden@example.invalid", "a@b.c,b@c.d", "A <a@b.c>", "a..b@c.d", "bad", "a@b.c;")) {
                vm.editRecipient(recipient)
                vm.send(assertNotNull(vm.state.value.draft), false)
            }
            vm.editRecipient(ready.recipient)
            vm.editSubject("topic\ncc: hidden")
            vm.send(assertNotNull(vm.state.value.draft), false)
            vm.editSubject("safe")
            fake.sendPage = """<form action="https://elsewhere.invalid/cgi-bin/compose_send">content__html</form>"""
            vm.send(assertNotNull(vm.state.value.draft), false)
            assertIs<DomainError.ParseFailure>(vm.state.value.draft?.error)
            assertEquals(0, fake.sendRequests)
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun submissionRequiresNewSentIdAndMatchingRecipientAndNeverRepeats() {
        for (mode in listOf("old", "other", "timeout")) {
            val fake = MailFake().apply {
                if (mode == "old") sentId = "old"
                if (mode == "other") sentTo = "other@example.invalid"
                reject = mode == "timeout"
            }
            val vm = fake.vm(InMemorySecureStorage())
            try {
                val ready = vm.prepareLetter()
                vm.send(ready, false)
                val held = assertNotNull(vm.state.value.draft)
                assertTrue(held.unconfirmed)
                assertEquals(ready.body, held.body)
                vm.send(held, false)
                vm.refresh(true)
                assertEquals(1, fake.sendRequests)
                assertTrue(vm.state.value.feedback.isEmpty())
            } finally { vm.viewModelScope.cancel() }
        }
    }

    @Test fun preflightVpnConflictRequiresFreshConfirmationAndDoubleTapCannotDuplicate() {
        val fake = MailFake()
        val vm = fake.vm(InMemorySecureStorage())
        try {
            val ready = vm.prepareLetter()
            fake.conflict = true
            vm.send(ready, false)
            val retry = assertNotNull(vm.state.value.draft)
            assertIs<DomainError.VpnConflict>(retry.error)
            vm.refresh(true)
            assertEquals(0, fake.sendRequests)
            val gate = CompletableDeferred<Unit>()
            fake.sendGate = gate
            vm.send(retry, true)
            assertTrue(vm.state.value.busy)
            vm.send(retry, true)
            vm.discardDraft()
            assertNotNull(vm.state.value.draft)
            gate.complete(Unit)
            assertNull(vm.state.value.draft)
            assertEquals(1, fake.sendRequests)
            assertNull(fake.sentForm?.get("ReAndFwMailid"))
        } finally { vm.viewModelScope.cancel() }
    }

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

    @Test fun opaqueAutomaticReadIsReconciledWithoutReplayingTheWrite() = kotlinx.coroutines.runBlocking<Unit> {
        val fake = MailFake().apply { opaqueAcknowledgement = true; readBack = "false" }
        val storage = InMemorySecureStorage()
        val vm = fake.vm(storage)
        try {
            vm.openMessage("item0")
            val state = vm.state.value
            assertNull(state.error)
            assertEquals("", state.feedback)
            assertFalse(state.busy)
            assertFalse(assertNotNull(state.detail).envelope.isUnread)
            assertFalse(state.messages.single().isUnread)
            assertEquals(0, state.folders.first().unreadCount)
            assertEquals(0, vm.headline.value.totalUnread)
            assertFalse(vm.headline.value.latestMessages.single().isUnread)
            vm.closeMessage()
            vm.openMessage("item0")
            assertEquals(1, fake.posts)
            assertEquals(listOf("0", "0"), fake.pages)
            assertFalse("body-only" in assertNotNull(storage.read(StorageNamespace.MAIL, "inbox.v1")))
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun automaticReadCannotTurnAnUnconfirmedFlagIntoABodyError() {
        for (value in listOf("true", "null", "invalid")) {
            val fake = MailFake().apply { opaqueAcknowledgement = true; readBack = value }
            val vm = fake.vm(InMemorySecureStorage())
            try {
                vm.openMessage("item0")
                val state = vm.state.value
                assertNull(state.error)
                assertTrue(state.feedback.contains("已读状态"))
                assertFalse(state.busy)
                assertTrue(assertNotNull(state.detail).envelope.isUnread)
                assertTrue(state.messages.single().isUnread)
                assertEquals(1, vm.headline.value.totalUnread)
                assertEquals(1, fake.posts)
                assertEquals(listOf("0", "0"), fake.pages)
            } finally { vm.viewModelScope.cancel() }
        }
    }

    @Test fun readBackUsesTheDisplayedSearchPageAndDoesNotReopenClosedDetail() {
        val gate = CompletableDeferred<Unit>()
        val fake = MailFake().apply {
            opaqueAcknowledgement = true
            readBack = "false"
            readBackGate = gate
        }
        val vm = fake.vm(InMemorySecureStorage())
        try {
            vm.search("test")
            vm.submitSearch()
            vm.nextPage()
            vm.refreshHeadline()
            vm.openMessage("item1")
            assertTrue(vm.state.value.busy)
            assertEquals("test", fake.search)
            assertEquals("1", fake.pages.last())
            vm.closeMessage()
            gate.complete(Unit)
            assertNull(vm.state.value.detail)
            assertNull(vm.state.value.error)
            assertFalse(vm.state.value.busy)
            assertFalse(vm.state.value.messages.last().isUnread)
            assertTrue(vm.state.value.messages.first().isUnread)
            assertEquals(1, fake.posts)
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun readBackVpnRetryReloadsOnlyTheList() {
        val fake = MailFake().apply { opaqueAcknowledgement = true; readBackConflict = true }
        val vm = fake.vm(InMemorySecureStorage())
        try {
            vm.openMessage("item0")
            assertIs<DomainError.VpnConflict>(vm.state.value.error)
            fake.readBackConflict = false
            vm.refresh(true)
            assertNull(vm.state.value.error)
            assertEquals(1, fake.posts)
        } finally { vm.viewModelScope.cancel() }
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

    @Test fun previewCannotSendMail() {
        val preview = MailPreview(Dispatchers.Unconfined)
        try {
            val vm = preview.viewModel
            val original = vm.state.value.messages
            val mail = original.first()
            vm.openMessage(mail.mailId)
            assertFalse(assertNotNull(vm.state.value.detail).envelope.isUnread)
            vm.compose(true)
            vm.editBody("preview")
            vm.send(assertNotNull(vm.state.value.draft), false)
            assertIs<DomainError.ParseFailure>(vm.state.value.draft?.error)
            vm.discardDraft()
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

    @Test fun logoutDuringWriteCannotPublishOldAccountOrReplayTheAction() = kotlinx.coroutines.runBlocking<Unit> {
        val storage = InMemorySecureStorage()
        val fake = MailFake().apply { switchDuringWrite = true }
        val vm = fake.vm(storage)
        vm.toggleStar("item0")
        assertEquals(1, fake.posts)
        assertEquals(0, fake.validations)
        assertNull(vm.state.value.draft)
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
    @Test fun offlineAccessRequiresVerifiedLocalScopeAndClearsOnSignOut() = kotlinx.coroutines.runBlocking<Unit> {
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

    @Test fun relativeFrameCompletesLoginBeforeListingAndIsNotReopenedOnRefresh() {
        val fake = MailFake().apply { relativeLanding = true }
        val vm = fake.vm(InMemorySecureStorage())
        try {
            assertEquals("item0", vm.state.value.messages.single().mailId)
            vm.refresh(false)
            assertNull(vm.state.value.error)
            assertEquals(1, fake.frames)
            assertEquals(1, fake.grants)
            assertEquals(0, fake.posts)
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun relativeFrameRequiresOneUnambiguousSiblingOnTheSchoolMailbox() {
        val target = MailLanding.loginRedirect(
            """<script>var base = location.host; var next = "frame_html?sid=synthetic&amp;lang=zh";</script>""",
        )
        assertEquals("https://mail.ujs.edu.cn/cgi-bin/frame_html?sid=synthetic&lang=zh", target)
        for (value in listOf(
            "'https://outside.invalid/cgi-bin/frame_html?sid=synthetic'",
            "'../frame_html?sid=synthetic'", "'frame_html?sid='",
            "'frame_html?sid=a&amp;sid=b'", "'frame_html?sid=a'; 'frame_html?sid=b'",
            "'frame_html?sid=a#fragment'", "'frame_html?sid=a\\\\b'",
        )) assertFailsWith<CampusFailure> { MailLanding.loginRedirect(value) }
    }

    @Test fun richTextIsRebuiltWithNoActiveContentOrTracking() {
        val body = MailHtmlSanitizer.sanitize("""<SCRIPT>hidden</SCRIPT><iframe>hidden</iframe><object>hidden</object><embed><img src='https://invalid/'><b onclick=run()>hello</b><a href="javascript:void(0)">x</a><a href='https://example.invalid/'>open</a>""")
        for (bad in listOf("hidden", "script", "onclick", "<img", "<embed", "<object", "<iframe")) assertFalse(body.contains(bad, true))
        assertEquals("1 < 2 and 3 > 2", MailHtmlSanitizer.plainText("1 < 2 and 3 > 2"))
        assertTrue("<b>hello</b>" in body && "https://example.invalid/" in body)
    }

    @Test fun selfClosingHiddenTagsPreserveTheRestOfTheMessage() {
        for (tag in listOf(
            "<svg/>", "<svg />", "<SVG / >", """<svg width="16" height="16"/>""",
            """<svg title='a > b' onload="run()"/>""", "<iframe/>", "<style/>", "<head/>",
            """<script src="x.js"/>""", "<object data=https://example.invalid/ />", "<math/>", "<template/>",
        )) {
            val raw = "before${tag}after"
            assertEquals(MailHtmlSanitizer.sanitize("beforeafter"), MailHtmlSanitizer.sanitize(raw), tag)
            assertEquals("beforeafter", MailHtmlSanitizer.plainText(raw), tag)
        }
    }

    @Test fun pairedHiddenTagsKeepTheirContentsHiddenEvenWhenAttributesEndInSlashes() {
        for (tag in listOf("script", "style", "iframe", "object", "svg", "math", "template", "head")) {
            for (attributes in listOf("", " src=https://example.invalid/", " src = https://example.invalid/ ", " title='/> '")) {
                val raw = "before<$tag$attributes><b>hidden</b></$tag>after"
                assertEquals(MailHtmlSanitizer.sanitize("beforeafter"), MailHtmlSanitizer.sanitize(raw), raw)
                assertEquals("beforeafter", MailHtmlSanitizer.plainText(raw), raw)
            }
        }
    }

    @Test fun contentFollowingSelfClosingTagsStillUsesTheFormattingAllowlist() {
        val raw = """<svg onload="run()"/><img src="x" onerror="run()"><script>hidden</script><b onclick="run()">safe</b>"""
        assertEquals(MailHtmlSanitizer.sanitize("<b>safe</b>"), MailHtmlSanitizer.sanitize(raw))
        assertEquals("safe", MailHtmlSanitizer.plainText(raw))
    }

    @Test fun retryIsBoundedAndNoInMemoryGrantOrBodyIsCached() = kotlinx.coroutines.runBlocking<Unit> {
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
        vm.compose(true)
        vm.editBody("private-draft")
        assertNotNull(vm.state.value.draft)
        val cache = assertNotNull(storage.read(StorageNamespace.MAIL, "inbox.v1"))
        assertFalse("private-draft" in cache || "body-only" in cache || "synthetic" in cache || "sid=" in cache)
        fake.offline = true
        fake.cacheScope.value = "scope-b"
        assertNull(vm.state.value.draft)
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
