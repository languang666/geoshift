package app.geoshift.data.net

import app.geoshift.core.Geo
import app.geoshift.core.LatLon
import app.geoshift.data.Place
import app.geoshift.map.MapSource
import org.junit.Assert.*
import org.junit.Test

class ReverseAddressTest {
    private val point = LatLon(31.2304, 121.4737)

    @Test fun coordinateLabelDoesNotSkipLookup() {
        assertEquals("", Place("31.2304,121.4737", "坐标（WGS-84）", point, coordinateOnly = true).presetAddress)
        assertEquals("人民广场", Place("人民广场", "", point).presetAddress)
        assertEquals("黄浦区", Place("人民广场", "黄浦区", point).presetAddress)
    }

    @Test fun mapTapRoundTripsToSameWgsPointOnAllLayers() {
        for (layer in MapSource.entries) {
            val display = layer.toDisplay(point)
            if (layer == MapSource.AMAP) assertNotEquals(point, display) else assertEquals(point, display)
            assertTrue(layer.name, Geo.distance(point, layer.toWgs(display)) < 0.1)
        }
    }

    @Test fun preservesDistrictStreetAndActualHouseNumber() {
        val data = """{"name":"测试大厦","address":{"country_code":"cn","state":"上海市","city":"上海市",
            "city_district":"黄浦区","suburb":null,"neighbourhood":"测试小区","road":"测试路","house_number":"18号"}}"""
        assertEquals("上海市黄浦区测试小区测试路18号测试大厦", OpenGeocoder.parseReverse(data))
    }

    @Test fun recoversDistrictOnlyPresentInDisplayName() {
        val data = """{"name":"浙江电影院",
            "display_name":"浙江电影院, 123, 浙江中路, 中福城二期, 平望街社区, 南京东路街道, 上海市, 黄浦区, 上海市, 200085, 中国",
            "address":{"house_number":"123","road":"浙江中路","residential":"中福城二期",
            "quarter":"平望街社区","suburb":"南京东路街道","city":"上海市","state":"上海市","country_code":"cn"}}"""
        assertEquals("上海市黄浦区南京东路街道平望街社区中福城二期浙江中路123 · 浙江电影院", OpenGeocoder.parseReverse(data))
    }

    @Test fun noInferredHouseNumbersOrDuplicateRoad() {
        assertEquals("南京市测试街道测试街", OpenGeocoder.parseReverse(
            """{"name":"测试街","address":{"city":"南京市","township":"测试街道","pedestrian":"测试街"}}"""))
    }

    @Test fun preservesFullAddressWhenLocalFieldsAreIncomplete() {
        assertEquals("详细地址", OpenGeocoder.parseReverse("""{"display_name":"详细地址","address":{"city":"上海市"}}"""))
        assertEquals("12 Main St, London", OpenGeocoder.parseReverse(
            """{"display_name":"12 Main St, London","address":{"country_code":"gb","road":"Main St","house_number":"12"}}"""))
    }

    @Test fun malformedOrMissingAddressIsAMiss() {
        for (body in listOf("{}", "bad", """{"display_name":null}""", """{"error":"unavailable","name":"wrong"}"""))
            assertEquals("", OpenGeocoder.parseReverse(body))
    }
}
