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

        // 北京公开参考点，验证两步坐标转换的一致性
        val bd = ChaoxingGeo.wgs84ToBd09(39.90469, 116.40717)
        assertEquals(39.912358, bd.lat, 1e-5)
        assertEquals(116.4198151, bd.lng, 1e-5)
    }

    @Test
    fun coordinateAlignment_isRequiredBeforeComparingWithQdwz() {
        // 假设智慧学工 qdwz 范围点（BD-09）就是公开参考点
        val sampleWgs = ChaoxingGeoPoint(39.90469, 116.40717)
        val centerBd09 = ChaoxingGeo.wgs84ToBd09(sampleWgs.lat, sampleWgs.lng)
        val range = ChaoxingCheckRange(lng = centerBd09.lng, lat = centerBd09.lat, radius = 10.0)

        // 对齐到 BD-09 后判定正确（在 10 米范围内）
        assertTrue(ChaoxingGeo.isInsideRange(range, ChaoxingGeo.wgs84ToBd09(sampleWgs.lat, sampleWgs.lng)))
        // 原始 WGS-84 直接比：坐标不一致 → 误判不在范围
        assertFalse(ChaoxingGeo.isInsideRange(range, sampleWgs))
        // 只转 GCJ-02 仍会误判（官方 H5 用百度地图，qdwz 为 BD-09）
        val onlyGcj = ChaoxingGeo.wgs84ToGcj02(sampleWgs.lat, sampleWgs.lng)
        assertFalse(ChaoxingGeo.isInsideRange(range, onlyGcj))
        val offset = ChaoxingGeo.distanceMeters(sampleWgs.lat, sampleWgs.lng, centerBd09.lat, centerBd09.lng)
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
            ChaoxingGeoPoint(40.00, 120.00),
            ChaoxingGeoPoint(40.00, 120.01),
            ChaoxingGeoPoint(40.01, 120.01),
            ChaoxingGeoPoint(40.01, 120.00),
        )
        val range = ChaoxingCheckRange(
            lng = 120.005,
            lat = 40.005,
            radius = 0.0,
            path = polygon,
        )
        assertTrue(range.isPolygon)
        assertTrue(ChaoxingGeo.isInsideRange(range, ChaoxingGeoPoint(40.005, 120.005)))
        assertFalse(ChaoxingGeo.isInsideRange(range, ChaoxingGeoPoint(40.015, 120.005)))
        assertFalse(ChaoxingGeo.isInsideRange(range, ChaoxingGeoPoint(40.005, 120.015)))
    }
}
