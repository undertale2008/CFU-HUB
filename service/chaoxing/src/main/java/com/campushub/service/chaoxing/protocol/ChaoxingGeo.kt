package com.campushub.service.chaoxing.protocol

/** 经纬度点（纬度在前，便于与 Android Location 对齐） */
data class ChaoxingGeoPoint(
    val lat: Double,
    val lng: Double,
)

/**
 * 坐标系换算与距离/围栏判定（纯函数，可单测）。
 *
 * 背景：智慧学工查寝页（xgxt.cfu.edu.cn H5 chunk 61123）使用百度地图 JS API（BMap.Point/Circle/Polygon、
 * BMap.getDistance），把 batch.qdwz 的 lng/lat 直接画到 BMap 上；官方客户端原生定位回调返回坐标后，
 * 若类型不是 bd09 还会用 BMap.Convertor 转成 bd09。因此 qdwz 范围点与位置判定都在 **BD-09** 坐标系下。
 * Android LocationManager 返回的是 **WGS-84**，必须先 WGS-84 → GCJ-02 → BD-09 再与 qdwz 比较，
 * 否则在赤峰会偏 1.3~1.4 公里，导致「人就在宿舍却显示不在范围内」。
 *
 * 注意：这里的换算只用于距离/围栏判定与诊断展示，不会改变或伪造提交的定位；不用于任何规避校验的用途。
 */
object ChaoxingGeo {
    private const val PI = Math.PI
    private const val A = 6378245.0
    private const val EE = 0.00669342162296594323
    private const val X_PI = PI * 3000.0 / 180.0

    /** WGS-84（GPS/网络定位原始坐标）→ GCJ-02（国测局/高德坐标） */
    fun wgs84ToGcj02(lat: Double, lng: Double): ChaoxingGeoPoint {
        if (outOfChina(lat, lng)) return ChaoxingGeoPoint(lat, lng)
        var dLat = transformLat(lng - 105.0, lat - 35.0)
        var dLng = transformLng(lng - 105.0, lat - 35.0)
        val radLat = lat / 180.0 * PI
        var magic = Math.sin(radLat)
        magic = 1 - EE * magic * magic
        val sqrtMagic = Math.sqrt(magic)
        dLat = (dLat * 180.0) / ((A * (1 - EE)) / (magic * sqrtMagic) * PI)
        dLng = (dLng * 180.0) / (A / sqrtMagic * Math.cos(radLat) * PI)
        return ChaoxingGeoPoint(lat + dLat, lng + dLng)
    }

    /** GCJ-02 → BD-09（百度地图坐标，与智慧学工 qdwz 判定同系） */
    fun gcj02ToBd09(lat: Double, lng: Double): ChaoxingGeoPoint {
        val z = Math.sqrt(lng * lng + lat * lat) + 0.00002 * Math.sin(lat * X_PI)
        val theta = Math.atan2(lat, lng) + 0.000003 * Math.cos(lng * X_PI)
        return ChaoxingGeoPoint(
            lat = z * Math.sin(theta) + 0.006,
            lng = z * Math.cos(theta) + 0.0065,
        )
    }

    /** WGS-84 → BD-09（WGS-84 → GCJ-02 → BD-09） */
    fun wgs84ToBd09(lat: Double, lng: Double): ChaoxingGeoPoint {
        val gcj = wgs84ToGcj02(lat, lng)
        return gcj02ToBd09(gcj.lat, gcj.lng)
    }

    /** 球面距离（米），所有坐标必须处于同一坐标系 */
    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
            Math.sin(dLng / 2) * Math.sin(dLng / 2)
        return 2 * r * Math.asin(Math.sqrt(a.coerceIn(0.0, 1.0)))
    }

    /**
     * 判断 BD-09 坐标点是否落在查寝范围内（与官方 H5 `getIsInRange` 一致）：
     * - path 非空（≥3 个顶点）→ 多边形围栏（官方 BMapLib.GeoUtils.isPointInPolygon）
     * - 否则 → 以 (lat,lng) 为圆心、range 米为半径的圆（官方 BMap.getDistance <= range）
     */
    fun isInsideRange(range: ChaoxingCheckRange, point: ChaoxingGeoPoint): Boolean {
        if (range.isPolygon) return isPointInPolygon(point, range.path)
        if (range.radius <= 0.0) return false
        return distanceMeters(point.lat, point.lng, range.lat, range.lng) <= range.radius
    }

    /** 射线法判断点是否在多边形内（经纬度平面，校园尺度足够） */
    fun isPointInPolygon(point: ChaoxingGeoPoint, polygon: List<ChaoxingGeoPoint>): Boolean {
        if (polygon.size < 3) return false
        var inside = false
        var j = polygon.lastIndex
        for (i in polygon.indices) {
            val pi = polygon[i]
            val pj = polygon[j]
            val intersects = ((pi.lat > point.lat) != (pj.lat > point.lat)) &&
                (point.lng < (pj.lng - pi.lng) * (point.lat - pi.lat) / (pj.lat - pi.lat) + pi.lng)
            if (intersects) inside = !inside
            j = i
        }
        return inside
    }

    private fun outOfChina(lat: Double, lng: Double): Boolean =
        lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271

    private fun transformLat(x: Double, y: Double): Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x))
        ret += (20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * Math.sin(y * PI) + 40.0 * Math.sin(y / 3.0 * PI)) * 2.0 / 3.0
        ret += (160.0 * Math.sin(y / 12.0 * PI) + 320 * Math.sin(y * PI / 30.0)) * 2.0 / 3.0
        return ret
    }

    private fun transformLng(x: Double, y: Double): Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x))
        ret += (20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * Math.sin(x * PI) + 40.0 * Math.sin(x / 3.0 * PI)) * 2.0 / 3.0
        ret += (150.0 * Math.sin(x / 12.0 * PI) + 300.0 * Math.sin(x / 30.0 * PI)) * 2.0 / 3.0
        return ret
    }
}
