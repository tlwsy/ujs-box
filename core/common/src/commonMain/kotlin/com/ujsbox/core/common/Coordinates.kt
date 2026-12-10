package com.ujsbox.core.common

import kotlin.math.*

enum class CoordinateSystem { GCJ02, WGS84 }
data class GeoPoint(val latitude: Double, val longitude: Double, val coordinateSystem: CoordinateSystem) {
    init { require(latitude in -90.0..90.0 && longitude in -180.0..180.0) }
}
object CoordinateConverter {
    fun wgs84ToGcj02(point: GeoPoint): GeoPoint {
        require(point.coordinateSystem == CoordinateSystem.WGS84)
        val lat = point.latitude
        val lon = point.longitude
        if (lon !in 72.004..137.8347 || lat !in 0.8293..55.8271) return point.copy(coordinateSystem = CoordinateSystem.GCJ02)
        val x = lon - 105.0
        val y = lat - 35.0
        val wave = (20*sin(6*x*PI) + 20*sin(2*x*PI))*2/3
        val dLat = -100 + 2*x + 3*y + 0.2*y*y + 0.1*x*y + 0.2*sqrt(abs(x)) + wave +
            (20*sin(y*PI) + 40*sin(y*PI/3) + 160*sin(y*PI/12) + 320*sin(y*PI/30))*2/3
        val dLon = 300 + x + 2*y + 0.1*x*x + 0.1*x*y + 0.1*sqrt(abs(x)) + wave +
            (20*sin(x*PI) + 40*sin(x*PI/3) + 150*sin(x*PI/12) + 300*sin(x*PI/30))*2/3
        val rad = lat*PI/180
        val e2 = 0.00669342162296594323
        val magic = 1 - e2*sin(rad).pow(2)
        val axis = 6378245.0
        return GeoPoint(lat + dLat*180*magic*sqrt(magic)/(axis*(1-e2)*PI),
            lon + dLon*180*sqrt(magic)/(axis*cos(rad)*PI), CoordinateSystem.GCJ02)
    }
    fun gcj02ToWgs84(point: GeoPoint): GeoPoint {
        require(point.coordinateSystem == CoordinateSystem.GCJ02)
        var estimate = point.copy(coordinateSystem = CoordinateSystem.WGS84)
        repeat(6) {
            val forward = wgs84ToGcj02(estimate)
            estimate = estimate.copy(latitude = estimate.latitude + (point.latitude-forward.latitude),
                longitude = estimate.longitude + (point.longitude-forward.longitude))
        }
        return estimate
    }
}
