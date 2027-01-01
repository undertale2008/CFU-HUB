package com.campushub.service.tmall.protocol

import com.campushub.core.common.CampusResult
import com.campushub.core.data.CredentialStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import okhttp3.CookieJar

class TmallProtocolTest {

    // ---- TmallJson ----

    @Test
    fun json_matchesPythonCompactFormat() {
        val inner = TmallJson.stringify(
            linkedMapOf(
                "isv" to "CAMPUS",
                "businessType" to "WASH_AND_CARE",
                "resNo" to "tmxy700000000000001",
                "paymentChannel" to "TMXY_APP",
            ),
        )
        assertEquals(
            """{"isv":"CAMPUS","businessType":"WASH_AND_CARE","resNo":"tmxy700000000000001","paymentChannel":"TMXY_APP"}""",
            inner,
        )
        val outer = TmallJson.stringify(
            linkedMapOf("requestType" to "DEVICE_INFO_GET", "requestJson" to inner),
        )
        assertEquals(
            """{"requestType":"DEVICE_INFO_GET","requestJson":"{\"isv\":\"CAMPUS\",\"businessType\":\"WASH_AND_CARE\",\"resNo\":\"tmxy700000000000001\",\"paymentChannel\":\"TMXY_APP\"}"}""",
            outer,
        )
    }

    @Test
    fun json_mixedTypes_chineseNotEscaped() {
        val s = TmallJson.stringify(
            linkedMapOf("campuses" to listOf("北京", "A"), "n" to 500960, "ok" to true, "nil" to null),
        )
        assertEquals("""{"campuses":["北京","A"],"n":500960,"ok":true,"nil":null}""", s)
    }

    // ---- 签名 / token ----

    @Test
    fun sign_goldenVectors() {
        val data =
            """{"requestType":"DEVICE_INFO_GET","requestJson":"{\"isv\":\"CAMPUS\",\"businessType\":\"WASH_AND_CARE\",\"resNo\":\"tmxy700000000000001\",\"paymentChannel\":\"TMXY_APP\"}"}"""
        assertEquals(
            "cfd51204852100e02feb6df196feab5b",
            TmallMtopClient.sign("8e1c9b7a5d2f4a6b", "1760000000000", "12574478", data),
        )
        val data2 = """{"campuses":["北京","A"],"n":500960,"ok":true,"nil":null}"""
        assertEquals(
            "822ea462ce875e002b0c1f512b68b7f9",
            TmallMtopClient.sign("8e1c9b7a5d2f4a6b", "1760000000000", "12574478", data2),
        )
    }

    @Test
    fun parseToken_stripsTimestampAndToleratesMissingUnderscore() {
        assertEquals("abc123", TmallMtopClient.parseToken("abc123_1760000000000"))
        assertEquals("", TmallMtopClient.parseToken(null))
        assertEquals("", TmallMtopClient.parseToken(""))
        assertEquals("abc123", TmallMtopClient.parseToken("abc123"))
    }

    // ---- 错误 ----

    @Test
    fun mtopError_mapsCodesAndRetryable() {
        val expired = TmallMtopException(listOf("FAIL_SYS_SESSION_EXPIRED::登录态过期"))
        assertEquals("FAIL_SYS_SESSION_EXPIRED", expired.code)
        assertTrue(expired.retryable)
        assertTrue(expired.loginExpired)
        assertTrue(expired.human().contains("重新导入"))

        // 淘宝把 EXPIRED 拼成 EXOIRED，别「修正」它
        assertTrue(TmallMtopException(listOf("FAIL_SYS_TOKEN_EXOIRED::x")).retryable)
        val unauth = TmallMtopException(listOf("FAIL_SYS_UNAUTHORIZED_ENTRANCE::x"))
        assertFalse(unauth.retryable)
        assertEquals("接口未授权", unauth.human())
        // 业务错误码在 ret 的详细文案里（参考项目 CODES 映射）
        val biz = TmallMtopException(listOf("FAIL_SYS_BIZPARAM_MISSED::缺参数"))
        assertFalse(biz.retryable)
        assertTrue(biz.human().contains("参数"))
    }

    // ---- 二维码解析 ----

    @Test
    fun parseQr_urlAndRawForms() {
        val cases = mapOf(
            "https://share.confong.cn/xh?id=tmxy700000000000001" to "tmxy700000000000001",
            "tmxy700000000000001" to "tmxy700000000000001",
            "700000001" to "700000001",
            "  https://share.confong.cn/xh?id=tmxy700000000000001&x=1  " to "tmxy700000000000001",
            "https://share.confong.cn/xh?deviceCode=tmxy700000000000001" to "tmxy700000000000001",
        )
        for ((raw, expect) in cases) {
            val d = TmallParsing.parseQr(raw)
            assertNotNull("解析 $raw", d)
            assertEquals("解析 $raw", expect, d!!.code)
            assertEquals("解析 $raw raw", raw.trim(), d.raw)
        }
        assertNull(TmallParsing.parseQr("https://example.com/hello"))
        assertNull(TmallParsing.parseQr(""))
        assertNull(TmallParsing.parseQr("12345"))
        assertNull(TmallParsing.parseQr("tmxy123"))
    }

    @Test
    fun scannedCode_deviceIdStripsTmxyPrefix() {
        assertEquals("700000000000001", TmallParsing.parseQr("https://share.confong.cn/xh?id=tmxy700000000000001")!!.deviceId)
        assertNull(TmallParsing.parseQr("700000001")!!.deviceId)
    }

    // ---- 设备信息解析 ----

    private val deviceInfoBody = """
        {"api":"mtop.tmall.campus.share.applet.general.device.info","data":{"data":{
          "deviceResponse":{
            "deviceCode":"700000001","deviceId":"700000000000001","deviceName":"示例直饮水机",
            "address":"测试点","buildingName":"示例楼","campusAreaName":"赤峰大学",
            "onlineStatus":"ONLINE","deviceCanUse":true,"runningStatus":"IDLE",
            "faultStatus":"WELL_FUNCTIONING","faultInfo":""
          },
          "bizTimeConfig":{"isInBusinessTime":true}
        }},"ret":["SUCCESS::调用成功"],"v":"1.0"}
    """.trimIndent()

    @Test
    fun parseDeviceInfo_extractsDeviceFields() {
        val d = TmallParsing.parseDeviceInfo(deviceInfoBody, "tmxy700000000000001")
        assertNotNull(d)
        assertEquals("700000001", d!!.resNo)
        assertEquals("700000000000001", d.deviceId)
        assertEquals("示例直饮水机", d.name)
        assertEquals("示例楼 · 测试点", d.location)
        assertEquals("赤峰大学", d.campus)
        assertTrue(d.online)
        assertTrue(d.canUse)
        assertTrue(d.inBusinessTime)
        assertEquals("", d.faultText)
        assertTrue(d.unlockable)
    }

    @Test
    fun parseDeviceInfo_offlineOrFaultIsNotUnlockable() {
        val body = deviceInfoBody
            .replace("\"onlineStatus\":\"ONLINE\"", "\"onlineStatus\":\"OFFLINE\"")
            .replace("\"isInBusinessTime\":true", "\"isInBusinessTime\":false")
        val d = TmallParsing.parseDeviceInfo(body, "700000001")!!
        assertFalse(d.online)
        assertFalse(d.inBusinessTime)
        assertFalse(d.unlockable)

        val fault = deviceInfoBody.replace("\"faultInfo\":\"\"", "\"faultInfo\":\"滤芯到期\"")
        assertEquals("滤芯到期", TmallParsing.parseDeviceInfo(fault, "700000001")!!.faultText)
        assertFalse(TmallParsing.parseDeviceInfo(fault, "700000001")!!.unlockable)
    }

    @Test
    fun parseDeviceInfo_rejectsUnexpectedStructure() {
        assertNull(TmallParsing.parseDeviceInfo("{}", "700000001"))
        assertNull(TmallParsing.parseDeviceInfo("""{"data":{"data":{}}}""", "700000001"))
        assertNull(TmallParsing.parseDeviceInfo("not json", "700000001"))
    }

    @Test
    fun parseStartResult_readsOrderIds() {
        val body = """{"data":{"isvOrderId":"1001","shareServiceInfoId":"1002"},"ret":["SUCCESS::调用成功"]}"""
        val r = TmallParsing.parseStartResult(body)
        assertEquals("1001", r.isvOrderId)
        assertEquals("1002", r.serviceInfoId)
        assertEquals(body, r.raw)

        val empty = TmallParsing.parseStartResult("""{"data":null}""")
        assertEquals("", empty.isvOrderId)
        assertEquals("", empty.serviceInfoId)
    }

    // ---- Cookie 解析 / 吸收 ----

    @Test
    fun cookieImport_parsesCookieHeaderLines() {
        val map = TmallCookieImport.parse("Cookie: cookie2=abc123; _m_h5_tk=tok_999; _tb_token_=xyz")
        assertEquals("abc123", map["cookie2"])
        assertEquals("tok_999", map["_m_h5_tk"])
        assertEquals("xyz", map["_tb_token_"])

        val multi = TmallCookieImport.parse(
            "cookie2=one; Domain=.confong.cn; Path=/\n_m_h5_tk=tk_1; Path=/\nsecure=1; HttpOnly",
        )
        assertEquals("one", multi["cookie2"])
        assertEquals("tk_1", multi["_m_h5_tk"])
        assertFalse(multi.containsKey("Domain"))
        assertFalse(multi.containsKey("secure"))
        assertFalse(multi.containsKey("HttpOnly"))
    }

    @Test
    fun cookieImport_parsesJsonObject() {
        val map = TmallCookieImport.parse("""{"cookie2":"c2","_m_h5_tk":"t_2"}""")
        assertEquals("c2", map["cookie2"])
        assertEquals("t_2", map["_m_h5_tk"])
    }

    @Test
    fun cookieAbsorb_cookie2OnlyAcceptsConfongDomain() {
        val jar = linkedMapOf("cookie2" to "old-confong", "x" to "1")
        TmallCookieRules.absorb(
            jar,
            listOf(
                "cookie2=taobao-one; Domain=.taobao.com; Path=/",
                "cookie2=confong-new; Domain=.confong.cn; Path=/",
                "cookie2=taobao-two; Domain=.taobao.com; Path=/",
            ),
        )
        assertEquals("confong-new", jar["cookie2"])
        assertEquals("1", jar["x"])

        // 没有 cookie2 时允许先收下（应用内首次导入）
        val fresh = linkedMapOf<String, String>()
        TmallCookieRules.absorb(fresh, listOf("cookie2=seed; Domain=.taobao.com; Path=/"))
        assertEquals("seed", fresh["cookie2"])
        assertTrue(TmallCookieRules.isConfongScoped("cookie2=x; Domain=.confong.cn; Path=/"))
        assertFalse(TmallCookieRules.isConfongScoped("cookie2=x; Domain=.taobao.com; Path=/"))
    }

    // ---- TmallClient（内存 CredentialStore，无网络） ----

    private class MemoryStore : CredentialStore {
        val map = mutableMapOf<String, String>()
        override suspend fun put(serviceId: String, key: String, value: String) {
            map["$serviceId/$key"] = value
        }
        override suspend fun get(serviceId: String, key: String): String? = map["$serviceId/$key"]
        override suspend fun remove(serviceId: String, key: String) {
            map.remove("$serviceId/$key")
        }
        override suspend fun clear(serviceId: String) {
            map.keys.removeAll { it.startsWith("$serviceId/") }
        }
    }

    @Test
    fun client_importCookies_requiresCookie2_andPersists() = runBlocking {
        val store = MemoryStore()
        val client = TmallClient(store)

        val missing = client.importCookies("_m_h5_tk=tk_1; foo=bar")
        assertTrue(missing is CampusResult.Failure)

        val ok = client.importCookies("cookie2=cm-secret; _m_h5_tk=tk_1; _tb_token_=tb")
        assertTrue(ok is CampusResult.Success)
        assertEquals("cm-secret", client.session?.get("cookie2"))

        val restored = TmallClient(store).restore()
        assertEquals("cm-secret", restored?.get("cookie2"))
        assertEquals("tk_1", restored?.get("_m_h5_tk"))
    }

    @Test
    fun client_defaultHttpClient_disablesOkHttpCookieJar() {
        // OkHttp BridgeInterceptor 会无条件用 jar 覆盖手动 Cookie 头；Tmall 的 Cookie 必须由
        // TmallMtopClient 自己管理，否则 mtop 首调 Set-Cookie 后导入的 .confong.cn cookie2 会丢。
        val client = TmallClient(MemoryStore())
        assertSame(CookieJar.NO_COOKIES, client.httpForTest().cookieJar)
    }

    @Test
    fun client_devices_addUpdateRemoveAndCap() = runBlocking {
        val client = TmallClient(MemoryStore())
        val d1 = TmallWaterDevice(
            query = "tmxy700000000000001", resNo = "700000001", deviceId = "700000000000001",
            name = "示例直饮水机", address = "测试点", building = "示例楼", campus = "赤峰大学",
            online = true, canUse = true, inBusinessTime = true, runningStatus = "IDLE", faultText = "",
        )
        assertTrue(client.rememberDevice(d1) is CampusResult.Success)
        assertEquals(1, client.devices().size)

        // 同一 resNo 再导入只更新信息，不重复、不覆盖上次使用时间
        val touched = client.touchDevice("700000001")
        assertEquals(1, touched.size)
        assertTrue(touched.first().lastUsedAt > 0)
        val oldAt = client.devices().first().lastUsedAt
        client.rememberDevice(d1.copy(name = "新名字"))
        val after = client.devices().first()
        assertEquals("新名字", after.name)
        assertEquals(oldAt, after.lastUsedAt)

        // 上限 30 台
        repeat(29) { i ->
            val r = client.rememberDevice(d1.copy(resNo = "7000000${10 + i}", deviceId = "dev$i"))
            assertTrue(r is CampusResult.Success)
        }
        assertEquals(30, client.devices().size)
        val overflow = client.rememberDevice(d1.copy(resNo = "700000099"))
        assertTrue(overflow is CampusResult.Failure)

        val left = client.removeDevice("700000001")
        assertEquals(29, left.size)
        assertFalse(left.any { it.resNo == "700000001" })
    }

    @Test
    fun client_unlockAndQuery_withoutSessionFailsGracefully() = runBlocking {
        val client = TmallClient(MemoryStore())
        val q = client.queryDevice("not-a-qr")
        assertTrue(q is CampusResult.Failure)

        val validQr = client.queryDevice("tmxy700000000000001")
        assertTrue(validQr is CampusResult.Failure)
        assertTrue((validQr as CampusResult.Failure).message.contains("请先导入"))

        val unlock = client.unlock(TmallSavedDevice("700000001", "", "饮水机", "", 0))
        assertTrue(unlock is CampusResult.Failure)
        assertTrue((unlock as CampusResult.Failure).message.contains("请先导入"))

        val stop = client.stop("700000001", "700000001")
        assertTrue(stop is CampusResult.Failure)
    }

    @Test
    fun client_logoutClearsCookiesButKeepsDevices() = runBlocking {
        val store = MemoryStore()
        val client = TmallClient(store)
        client.importCookies("cookie2=cm-secret")
        client.rememberDevice(
            TmallWaterDevice(
                "700000001", "700000001", "700000000000001", "饮水机", "", "", "",
                true, true, true, "IDLE", "",
            ),
        )
        client.logout()
        assertNull(client.session)
        assertNull(TmallClient(store).restore())
        assertEquals(1, client.devices().size)
    }
}
