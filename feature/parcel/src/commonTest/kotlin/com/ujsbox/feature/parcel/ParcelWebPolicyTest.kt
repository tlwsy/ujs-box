package com.ujsbox.feature.parcel

import kotlin.test.*

class ParcelWebPolicyTest {
    private val policy = ParcelWebPolicy

    @Test fun officialEntriesRequireExactPathsAndOrigins() {
        val identity = policy.TAOBAO_IDENTITY_URL
        assertTrue(policy.isTaobaoIdentityEntry("$identity?login=1#verify"))
        assertTrue(policy.isTaobaoIdentityEntry(identity.replace("pages-fast", "pages")))
        assertTrue(policy.isTaobaoParcelsEntry(policy.TAOBAO_PARCELS_URL))
        assertTrue(policy.isCainiaoIdentityEntry(policy.CAINIAO_IDENTITY_URL))
        assertFalse(policy.isCainiaoIdentityEntry(policy.CAINIAO_IDENTITY_URL.replace("page.", "www.")))
        assertFalse(policy.isTaobaoIdentityEntry("$identity/other"))
        assertFalse(policy.isTaobaoIdentityEntry(identity.replace("pages-fast", "login")))
        assertFalse(policy.isTaobaoParcelsEntry(policy.TAOBAO_ADD_PACKAGE_URL))
        assertEquals(ParcelNavigationDecision.ALLOW_CONTENT, policy.classifyNavigation(policy.TAOBAO_ADD_PACKAGE_URL))
    }

    @Test fun rejectsAmbiguousAuthoritiesSchemesAndControls() {
        listOf("", " ", "http://taobao.com", "//taobao.com", "taobao://open", "intent://taobao.com",
            "javascript:void(0)", "https:///taobao.com", "https://taobao.com.evil.test", "https://eviltaobao.com",
            "https://taobao.com@evil.test", "https://x@taobao.com", "https://x%40.taobao.com",
            "https://taobao.com:0", "https://taobao.com:443:443", "https://taobao.com:",
            "https://taobao.com:0443", "https://.taobao.com", "https://bad..taobao.com",
            "https://-bad.taobao.com", "https://a\\@taobao.com", "https://taobao.com/a\\b",
            "https://taobao.com/\t", "https://taobao.com/a b", "https://taobao.com/\u007f",
            "https://taobao.com/\u0000", "https://taobao.com/中文　空格", "https://ｘ.taobao.com",
        ).forEach {
            assertFalse(policy.isAllowedNavigationUrl(it), it)
            assertEquals(ParcelNavigationDecision.BLOCK_EXTERNAL, policy.classifyNavigation(it))
        }
        val limit = "https://taobao.com/".padEnd(8192, 'a')
        assertTrue(policy.isAllowedNavigationUrl(limit))
        assertFalse(policy.isAllowedNavigationUrl(limit + "a"))
    }

    @Test fun separatesLoginAndChallengeFromContent() {
        for (root in listOf("taobao.com", "tmall.com", "alipay.com", "cainiao.com", "alibaba.com")) {
            assertTrue(policy.isAllowedNavigationUrl("HTTPS://$root:443?q=1"))
            assertTrue(policy.isAllowedNavigationUrl("https://a.b.$root/测试?x=@"))
            for (prefix in listOf("login", "passport", "aq", "sec")) {
                assertTrue(policy.isAuthOrChallengeUrl("https://$prefix.$root"))
            }
        }
        for (segment in listOf("userLogin.htm", "punish", "verify-me", "BAXIA")) {
            assertEquals(ParcelNavigationDecision.ALLOW_AUTH_OR_CHALLENGE,
                policy.classifyNavigation("https://m.taobao.com/path/$segment/end"))
        }
        assertFalse(policy.isAuthOrChallengeUrl("https://login.invalid/login"))
        assertFalse(policy.isAuthOrChallengeUrl("https://taobao.com/path?q=/login#verify"))
        assertTrue(policy.isAllowedNavigationUrl("https://terms.alicdn.com/legal-agreement/terms/a.html"))
        assertTrue(policy.isAllowedNavigationUrl("https://ynuf.aliapp.org/check"))
        assertTrue(policy.isAllowedNavigationUrl("https://a.alipayobjects.com/auth"))
        assertEquals(
            ParcelNavigationDecision.ALLOW_AUTH_OR_CHALLENGE,
            policy.classifyNavigation("https://pass.fliggy.com/addsitecookies?redirectURL=https://pages-fast.m.taobao.com/"),
        )
        assertEquals(
            ParcelNavigationDecision.ALLOW_AUTH_OR_CHALLENGE,
            policy.classifyNavigation("https://pass.1688.com/addsitecookies"),
        )
    }

    @Test fun upgradesAllowlistedHttpAndDescribesBlockedWithoutLeakingQuery() {
        assertEquals(
            "https://pages-fast.m.taobao.com/wow/test?a=1",
            policy.upgradeAllowedHttpUrl("http://pages-fast.m.taobao.com/wow/test?a=1"),
        )
        assertNull(policy.upgradeAllowedHttpUrl("http://evil.example/steal"))
        assertNull(policy.upgradeAllowedHttpUrl("tbopen://m.taobao.com/open?token=secret"))

        val appSummary = policy.describeBlockedTarget("tbopen://m.taobao.com/tbopen/index.html?token=secret123")
        assertEquals(ParcelBlockedKind.EXTERNAL_APP_SCHEME, appSummary.kind)
        assertEquals("tbopen://", appSummary.label)
        assertFalse(policy.formatBlockedNotice("tbopen://m.taobao.com/?token=secret123").contains("secret123"))

        val hostSummary = policy.describeBlockedTarget("https://m.tb.cn/h.abc?cookie=secret456")
        assertEquals(ParcelBlockedKind.DISALLOWED_HOST, hostSummary.kind)
        assertEquals("m.tb.cn", hostSummary.label)
        assertFalse(policy.formatBlockedNotice("https://m.tb.cn/h.abc?cookie=secret456").contains("secret456"))
    }

    @Test fun bridgeExposesOnlyFixedProbeFieldsAndNoDataChannels() {
        val scripts = ParcelProjectionScripts
        val all = ParcelIdentitySource.entries.map {
            scripts.buildIdentityProbeAndProjectScript(it, true, true).also { script ->
                assertContains(script, "#ffffff")
                assertContains(script, "rotate(90deg)")
                assertContains(script, "transition:none")
                assertContains(script, "__ujsboxParcelRefresh")
            }
        } + scripts.buildParcelsProbeAndProjectScript(false)
        all.forEach {
            assertContains(it, "JSON.stringify({phase:phase,scanCodeVisible:!!scan,expanded:!!expanded})")
            assertContains(it, "window!==window.top")
        }
        assertContains(scripts.SCAN_CODE_VISIBILITY_SCRIPT, "naturalWidth>0")
        (all + scripts.SCAN_CODE_VISIBILITY_SCRIPT).forEach { script ->
            for (channel in listOf("postMessage", "cookie", "console.", ".value", ".src", "innerText",
                    "innerHTML", "toDataURL", "fetch(", "XMLHttpRequest", "localStorage", "sendBeacon")) {
                assertFalse(script.contains(channel, true), channel)
            }
        }
    }
}
