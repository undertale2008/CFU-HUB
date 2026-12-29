package com.campushub.service.chaoxing.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChaoxingGeoTest {

    @Test
    fun wgs84ToGcj02_matchesKnownBeijingVector() {
        val gcj = ChaoxingGeo.wgs84ToGcj02(39.90469, 116.40717)
        assertEquals(39.9060934, gcj.lat, 1e-5)
        assertEquals(116.4134124, gcj.lng, 1e-5)
        // 中国境外不偏移
        val outside = ChaoxingGeo.wgs84ToGcj02(35.0, 139.0)
        assertEquals(35.0, outside.lat, 1e-9)
        assertEquals(139.0, outside.lng, 1e-9)
    }

    @Test
    fun gcj02ToBd09_and_wgs84ToBd09_matchKnownVectors() {
        val bdFromGcj = ChaoxingGeo.gcj02ToBd09(39.9060934, 116.4134124)
        assertEquals(39.912358, bdFromGcj.lat, 1e-5)
        assertEquals(116.4198151, bdFromGcj.lng, 1e-5)

        // 赤峰市区（42.244278, 118.910250）WGS-84 → BD-09
        val bd = ChaoxingGeo.wgs84ToBd09(42.244278, 118.910250)
        assertEquals(42.2525642, bd.lat, 1e-5)
        assertEquals(118.9228, bd.lng, 1e-5)
    }

    @Test
    fun coordinateAlignment_isRequiredBeforeComparingWithQdwz() {
        // 假设智慧学工 qdwz 范围点（BD-09）就是宿舍所在位置
        val dormWgs = ChaoxingGeoPoint(42.244278, 118.910250)
        val centerBd09 = ChaoxingGeo.wgs84ToBd09(dormWgs.lat, dormWgs.lng)
        val range = ChaoxingCheckRange(lng = centerBd09.lng, lat = centerBd09.lat, radius = 10.0)

        // 对齐到 BD-09 后判定正确（在 10 米范围内）
        assertTrue(ChaoxingGeo.isInsideRange(range, ChaoxingGeo.wgs84ToBd09(dormWgs.lat, dormWgs.lng)))
        // 原始 WGS-84 直接比：偏约 1.38 公里 → 误判不在范围
        assertFalse(ChaoxingGeo.isInsideRange(range, dormWgs))
        // 只转 GCJ-02 仍偏约 0.88 公里 → 仍会误判（官方 H5 用百度地图，qdwz 为 BD-09）
        val onlyGcj = ChaoxingGeo.wgs84ToGcj02(dormWgs.lat, dormWgs.lng)
        assertFalse(ChaoxingGeo.isInsideRange(range, onlyGcj))
        val offset = ChaoxingGeo.distanceMeters(dormWgs.lat, dormWgs.lng, centerBd09.lat, centerBd09.lng)
        assertTrue("WGS-84 与 BD-09 偏差应超过 1000 米，实际 $offset", offset > 1000.0)
    }

    @Test
    fun distanceMeters_oneDegreeLatitude() {
        val d = ChaoxingGeo.distanceMeters(0.0, 0.0, 1.0, 0.0)
        assertEquals(111194.9, d, 1.0)
        assertEquals(0.0, ChaoxingGeo.distanceMeters(42.2, 118.9, 42.2, 118.9), 1e-6)
    }

    @Test
    fun isInsideRange_circleBoundary() {
        val center = ChaoxingGeoPoint(42.25, 118.9)
        val range = ChaoxingCheckRange(lng = center.lng, lat = center.lat, radius = 10.0)
        assertTrue(ChaoxingGeo.isInsideRange(range, center))
        // 往北 5 米（纬度 1 度 ≈ 111194.9 米）
        assertTrue(ChaoxingGeo.isInsideRange(range, ChaoxingGeoPoint(center.lat + 5.0 / 111194.9, center.lng)))
        // 往北 15 米 → 超出 10 米半径
        assertFalse(ChaoxingGeo.isInsideRange(range, ChaoxingGeoPoint(center.lat + 15.0 / 111194.9, center.lng)))
        // radius <= 0 不视为有效范围（不能把 0 米当成在范围内）
        assertFalse(ChaoxingGeo.isInsideRange(ChaoxingCheckRange(center.lng, center.lat, 0.0), center))
    }

    @Test
    fun isInsideRange_polygonFence() {
        val polygon = listOf(
            ChaoxingGeoPoint(42.2000, 118.9000),
            ChaoxingGeoPoint(42.2000, 118.9100),
            ChaoxingGeoPoint(42.2100, 118.9100),
            ChaoxingGeoPoint(42.2100, 118.9000),
        )
        val range = ChaoxingCheckRange(
            lng = 118.9050,
            lat = 42.2050,
            radius = 0.0,
            path = polygon,
        )
        assertTrue(range.isPolygon)
        assertTrue(ChaoxingGeo.isInsideRange(range, ChaoxingGeoPoint(42.2050, 118.9050)))
        assertFalse(ChaoxingGeo.isInsideRange(range, ChaoxingGeoPoint(42.2150, 118.9050)))
        assertFalse(ChaoxingGeo.isInsideRange(range, ChaoxingGeoPoint(42.2050, 118.9200)))
    }
}
