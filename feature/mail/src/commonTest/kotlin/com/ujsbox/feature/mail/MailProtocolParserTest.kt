package com.ujsbox.feature.mail

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CampusFailure
import kotlin.test.*

class MailProtocolParserTest {
    private val envelope = MailEnvelope(
        "sample-a", "1", "短主题", "摘要", "发件组", "from@example.invalid", "昨天", 1_700_000_000L,
        isUnread = true, isStarred = false, hasAttachment = false,
    )

    @Test
    fun foldersKeepServerOrderAndIndependentUnreadSummary() {
        val result = MailProtocolParser.folders(
            """{"RetCode":"0","alias":[{"DATA":"box@example.invalid"}],"folders":[{
              "totalnew":[{"DATA":"7"}],
              "sysfolders":[{"folder":[
                {"id":1,"DATA":"收件箱","unread":"3","total":9,"usedsize":"5 KB"},
                {"id":"2","DATA":"已发送","unread":0,"total":"1"}
              ]}],
              "userfolders":[{"folder":[{"id":"03","DATA":"样例","unread":1,"total":2}]}]
            }]}""",
        )
        assertEquals("box@example.invalid", result.accountAddress)
        assertEquals(7, result.totalUnread)
        assertEquals(
            listOf(MailFolder("1", "收件箱", 3, 9), MailFolder("2", "已发送", 0, 1), MailFolder("03", "样例", 1, 2)),
            result.folders,
        )
    }

    @Test
    fun emptyCustomFolderAndDateGroupDoNotHidePopulatedSiblings() {
        val mailbox = MailProtocolParser.folders(
            """{"alias":"fixture","folders":[{"totalnew":1,
                "sysfolders":[{"folder":[{"id":1,"DATA":"收件箱","unread":1,"total":1}]}],
                "userfolders":[{"DATA":""}]}]}""",
        )
        assertEquals("收件箱", mailbox.folders.single().name)
        val page = MailProtocolParser.page(
            """{"mails":[{"items":[{"count":"0","DATA":" ","type":"group"},
              {"count":1,"item":[{"id":"sample","folderid":"1"}]}],"nextpage":1}]}""",
        )
        assertEquals("sample", page.messages.single().mailId)
        assertEquals(1, page.nextPage)
        for (group in listOf("""{"count":1,"DATA":""}""", """{"DATA":"unexpected"}""", "{}")) {
            parseFailure { MailProtocolParser.page("""{"mails":[{"items":[$group]}]}""") }
        }
    }

    @Test
    fun readBackNeedsAnExplicitFlagOnExactlyOneMatchingMessageInTheSameFolder() {
        fun page(vararg rows: String) = MailProtocolParser.page(
            """{"mails":[{"items":[{"item":[${rows.joinToString()}]}]}]}""",
        )
        val row = """{"id":"sample-a","folderid":1,"unread":"false"}"""
        assertTrue(page(row).confirmsReadChange(envelope))
        assertFalse(page(row).confirmsReadChange(envelope.copy(isUnread = false)))
        assertFalse(page(row).confirmsReadChange(envelope.copy(folderId = "2")))
        assertFalse(page(row).confirmsReadChange(envelope.copy(mailId = "other")))
        assertFalse(page(row, row).confirmsReadChange(envelope))
        assertFalse(page("""{"id":"sample-a","folderid":1}""").confirmsReadChange(envelope))
        assertFalse(page().confirmsReadChange(envelope))
    }

    @Test
    fun pageFlattensGroupsAndKeepsSenderTimesAndFlags() {
        val page = MailProtocolParser.page(
            """{"mails":[{"prevpage":-1,"nextpage":[{"DATA":"1"}],"lastpage":2,"items":[
              {"item":[{"id":"sample-a","folderid":1,"subject":[{"DATA":"短主题"}],"abstract":[{"DATA":"摘要"}],
                "fromaddr":[{"DATA":"from@example.invalid"}],"senderlist":[{"sender":[{"name":"发件组"}]}],
                "realtime":"1700000000","datetime":"昨天","unread":"true","starflag":"0","attach":false}]},
              {"item":[]},
              {"item":[{"id":"sample-b","folderid":"03","subject":[],"abstract":null,
                "senderlist":[{"sender":[{"DATA":"通知组","addr":"robot@example.invalid"}]}],
                "realtime":"周一","totime":1800000000000,"unread":"false","starflag":1,"attach":"2"}]}
            ]}]}""",
        )
        assertEquals(1, page.nextPage)
        assertEquals(2, page.messages.size)
        assertEquals(envelope, page.messages.first())
        assertEquals(
            MailEnvelope("sample-b", "03", "", "", "通知组", "robot@example.invalid", "周一", 1_800_000_000L, false, true, true),
            page.messages.last(),
        )
    }

    @Test
    fun emptyPageIsDifferentFromMissingOrMalformedPage() {
        val page = MailProtocolParser.page("""{"RetCode":0,"mails":[{"items":[]}]}""")
        assertTrue(page.messages.isEmpty())
        assertEquals(-1, page.nextPage)
        assertEquals(0, MailProtocolParser.page("""{"nextpage":0,"mails":[{"items":[{"item":[]}]}]}""").nextPage)
        for (body in listOf(
            "{}", """{"mails":[{}]}""", """{"mails":[{"items":{}}]}""",
            """{"mails":[{"items":[],"nextpage":"2147483648"}]}""",
            """{"mails":[{"items":[{"item":[{"id":"sample-a","folderid":1},{"folderid":2}]}]}]}""",
            """{"mails":[{"items":[{"item":[{"id":"sample-a","folderid":" "}]}]}]}""",
            """{"mails":[{"items":[{"item":[{"id":false,"folderid":1}]}]}]}""",
        )) parseFailure { MailProtocolParser.page(body) }
    }

    @Test
    fun detailMergesHeadersAndOnlyExposesSanitizerOutputsAndAttachmentMetadata() {
        val raw = "<p>登录已过期</p><script>hiddenExample()</script>"
        val result = MailProtocolParser.detail(
            """{"RetCode":0,"mail":[{"id":"sample-a","subject":[{"DATA":"完整主题"}],
              "fromname":[{"DATA":"示例组"}],"fromaddr":"group@example.invalid","star":"true",
              "tdatetime":"周一 09:00","size":[{"DATA":"10 KB"}],
              "tolist":[{"to":[{"name":"通知组","addr":"to@example.invalid"},{"DATA":"other@example.invalid"}]}],
              "ccsingle":[{"email":"copy@example.invalid"}],"content":[{"DATA":"$raw"}],
              "attachlist":[{"attach":[{"filename":[{"DATA":"示例.txt"}],"size":"2 KB"}]}]
            }]}""", envelope,
        )
        assertEquals(envelope.copy(
            subject = "完整主题", senderName = "示例组", senderAddress = "group@example.invalid",
            displayTime = "周一 09:00", isStarred = true, hasAttachment = true,
        ), result.envelope)
        assertEquals(listOf("通知组 <to@example.invalid>", "other@example.invalid"), result.recipients)
        assertEquals(listOf("copy@example.invalid"), result.ccRecipients)
        assertEquals("10 KB", result.sizeLabel)
        assertEquals(MailHtmlSanitizer.sanitize(raw), result.sanitizedHtmlBody)
        assertEquals(MailHtmlSanitizer.plainText(raw), result.plainTextFallback)
        assertEquals("示例.txt", result.attachments.single().name)
        assertEquals("2 KB", result.attachments.single().sizeLabel)
    }

    @Test
    fun emptyBodyPreservesEnvelopeButMissingBodyOrDifferentIdentityFails() {
        val result = MailProtocolParser.detail("""{"mail":[{"content":[{"DATA":""}]}]}""", envelope)
        assertEquals(envelope, result.envelope)
        assertTrue(result.recipients.isEmpty() && result.ccRecipients.isEmpty() && result.attachments.isEmpty())
        assertEquals("", result.plainTextFallback)
        for (body in listOf(
            """{"mail":[]}""", """{"mail":[{"content":[{"DATA":null}]}]}""",
            """{"mail":[{"mailid":"different","content":[{"DATA":"other"}]}]}""",
        )) parseFailure { MailProtocolParser.detail(body, envelope) }
    }

    @Test
    fun authenticationFailuresTakePriorityOverMissingPayloadsAndPositiveFlags() {
        expired { MailProtocolParser.folders("""{"RetCode":"-2"}""") }
        expired { MailProtocolParser.page("""{"RetCode":1}""") }
        expired { MailProtocolParser.detail("""{"RetCode":0,"ErrMsg":"登录已过期"}""", envelope) }
        expired { MailProtocolParser.mutation("""{"success":true,"RetCode":12}""") }
        expired { MailProtocolParser.mutation("""{"error":"SESSION_EXPIRED"}""") }
        expired { MailProtocolParser.page("<html>请重新登录</html>") }
        expired { MailProtocolParser.page("""{"msg":"登录状态已失效"}""") }
    }

    @Test
    fun mutationRequiresAnUnambiguousJsonAcknowledgement() {
        MailProtocolParser.mutation("""{"RetCode":"0"}""")
        MailProtocolParser.mutation("""{"RetCode":0,"success":true,"RetMsg":"ok: \"done\""}""")
        for (body in listOf(
            "", "ok", "<html>success</html>", "[]", "{}", "true", "{RetCode:0}",
            """{"RetCode":0} trailing""", """{"payload":{"RetCode":0}}""", """{"success":true}""",
            """{"RetCode":null}""", """{"RetCode":false}""", """{"RetCode":"00"}""", """{"RetCode":0.0}""",
            """{"RetCode":[{"DATA":"0"}]}""", """{"RetCode":"bad","success":true}""",
            """{"RetCode":0,"success":false}""", """{"RetCode":0,"errcode":1}""",
            "{\"RetCode\":0,\"RetMsg\":\"invalid\nline\"}",
            """{"RetCode":0,"mails":[]}""", """{"RetCode":3,"RetCode":0}""",
        )) parseFailure { MailProtocolParser.mutation(body) }
    }

    @Test
    fun malformedJsonAndInvalidCountsDoNotEscapeAsRawExceptions() {
        parseFailure { MailProtocolParser.folders("""{"alias":[{"DATA":"private-example"}],"folders": [""") }
        parseFailure {
            MailProtocolParser.folders(
                """{"alias":[{"DATA":"private-example"}],"folders":[{"totalnew":-1,"sysfolders":[]}]}""",
            )
        }
    }

    private fun parseFailure(block: () -> Unit) {
        val failure = assertFailsWith<CampusFailure>(block = block)
        val error = assertIs<DomainError.ParseFailure>(failure.error)
        assertNull(failure.cause)
        assertFalse("private-example" in error.userMessage || "private-example" in failure.message.orEmpty())
    }

    private fun expired(block: () -> Unit) {
        val failure = assertFailsWith<CampusFailure>(block = block)
        assertIs<DomainError.AuthExpired>(failure.error)
        assertNull(failure.cause)
    }
}
