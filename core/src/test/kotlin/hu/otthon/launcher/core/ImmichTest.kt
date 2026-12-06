package hu.otthon.launcher.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** The photo library's answers and choices (Immich), on the plain JVM. */
class ImmichTest {
    @Test
    fun addresses() {
        assertEquals("http://192.168.2.10:8181", Immich.normalize(" 192.168.2.10:8181/ "))
        assertEquals("https://photos.example.com", Immich.normalize("https://photos.example.com/api"))
        assertEquals("", Immich.normalize("  "))
        assertEquals("http://192.168.2.2:8181", Immich.suggest("http://192.168.2.2:8123"))
        assertEquals("", Immich.suggest(null))
    }

    @Test
    fun whoseQuestions() {
        val all = Immich.timelineQuery(Immich.Whose.ALL, "me")
        assertEquals("me", all["userId"])
        assertEquals("true", all["withPartners"])
        assertEquals("timeline", all["visibility"])
        assertNull(Immich.timelineQuery(Immich.Whose.MINE, "me")["withPartners"])
        assertEquals("anna", Immich.timelineQuery("anna", "me")["userId"])
        val album = Immich.timelineQuery(Immich.Whose.ALL, "me", albumId = "a1")
        assertEquals("a1", album["albumId"])
        assertNull(album["userId"])
        assertNull(album["visibility"])
        assertEquals("/timeline/buckets?order=desc&userId=me", Immich.query("/timeline/buckets", Immich.timelineQuery("mine", "me").filterKeys { it != "visibility" }))
        val partners = listOf(Immich.User("anna", "Anna"))
        assertEquals("anna", Immich.validWhose("anna", partners))
        assertEquals(Immich.Whose.ALL, Immich.validWhose("gone", partners))
        assertEquals("Anna", Immich.whoseName("anna", partners))
        assertEquals("Mine", Immich.whoseName("mine", partners))
    }

    @Test
    fun monthsAndPhotos() {
        val b = Immich.buckets(JSONArray("""[{"timeBucket":"2026-12-01","count":12},{"timeBucket":"2025-12-01","count":0},{"timeBucket":"bad","count":3}]"""))
        assertEquals(1, b.size)
        assertEquals(2026, b[0].year)
        assertEquals(12, b[0].month)
        val month = JSONObject("""{
            "id":["a","b","c"],
            "ownerId":["me","anna","me"],
            "isImage":[true,false,true],
            "ratio":[1.5,0.5625,0],
            "fileCreatedAt":["2025-12-06T09:30:00.000Z","2024-12-06T23:30:00.000Z",null],
            "localOffsetHours":[1,1.5,null],
            "duration":[null,"0:01:12.000000",null],
            "isTrashed":[false,false,true],
            "city":["Győr",null,null],
            "country":["Hungary",null,null]
        }""")
        val a = Immich.bucketAssets(month)
        // the trashed one is left out
        assertEquals(listOf("a", "b"), a.map { it.id })
        assertEquals(10, a[0].taken!!.hour)
        assertEquals("Győr, Hungary", a[0].place)
        assertTrue(a[1].video)
        assertEquals("1:12", a[1].length)
        // 23:30 UTC + 1.5 hours: the next day where it was taken
        assertEquals(7, a[1].taken!!.dayOfMonth)
        assertEquals(1f, Immich.bucketAssets(JSONObject("""{"id":["x"],"ratio":[0]}"""))[0].ratio)
        assertNull(Immich.clock("0:00:00.000000"))
        assertEquals("1:02:03", Immich.clock("1:02:03.5"))
    }

    @Test
    fun onThisDay() {
        val today = LocalDate.of(2026, 12, 6)
        val months = listOf(Immich.Bucket("2026-12-01", 3), Immich.Bucket("2025-12-01", 2), Immich.Bucket("2023-12-01", 1), Immich.Bucket("2025-11-01", 4))
        assertEquals(listOf(2025, 2023), Immich.onThisDayBuckets(months, today).map { it.year })
        val month = JSONObject("""{
            "id":["a","b","c","d"],
            "ownerId":["me","anna","me","me"],
            "isImage":[true,true,true,true],
            "fileCreatedAt":["2025-12-06T10:00:00.000Z","2023-12-06T10:00:00.000Z","2025-12-07T10:00:00.000Z","2026-12-06T10:00:00.000Z"],
            "localOffsetHours":[0,0,0,0]
        }""")
        val days = Immich.onThisDay(Immich.bucketAssets(month), today)
        assertEquals(listOf(1, 3), days.keys.toList())
        assertEquals(listOf("a"), days[1]!!.map { it.id })
        assertEquals("anna", days[3]!![0].owner)
        assertEquals("3 years ago", Immich.yearsAgo(3))
    }

    @Test
    fun albumsPeopleAndSlideshow() {
        val albums = Immich.albums(JSONArray("""[
            {"id":"1","albumName":"Nyár","albumThumbnailAssetId":"x","assetCount":5,"shared":true,"endDate":"2024-08-01T00:00:00.000Z","owner":{"id":"anna"}},
            {"id":"2","albumName":"Üres","albumThumbnailAssetId":null,"assetCount":0},
            {"id":"3","albumName":"Karácsony","albumThumbnailAssetId":null,"assetCount":2,"endDate":"2025-12-24T00:00:00.000Z"}
        ]"""))
        assertEquals(listOf("3", "1"), albums.map { it.id })
        assertNull(albums[0].cover)
        assertEquals("anna", albums[1].owner)
        val people = Immich.people(JSONObject("""{"people":[{"id":"p1","name":"Bence"},{"id":"p2","name":""},{"id":"p3","name":"Rejtett","isHidden":true}]}"""))
        assertEquals(listOf("Bence"), people.map { it.name })
        val list = (1..20).map { Immich.Asset("$it", "me", it % 5 != 0, 1f, java.time.LocalDateTime.of(2020, 1, it, 0, 0), null, null, null) }
        val stills = Immich.slideshow(list, Immich.Order.OLDEST, videos = false, seed = 1)
        assertEquals(16, stills.size)
        assertEquals("1", stills.first().id)
        assertEquals(Immich.slideshow(list, Immich.Order.SHUFFLE, true, 7), Immich.slideshow(list, Immich.Order.SHUFFLE, true, 7))
        assertFalse(Immich.slideshow(list, Immich.Order.NEWEST, true, 0).first().id == "1")
    }

    @Test
    fun hungarianDates() {
        Lang.set("hu")
        try {
            assertEquals("2024. március", Immich.monthName(Immich.Bucket("2024-03-01", 1)))
            assertEquals("3 éve", Lang.tr(Immich.yearsAgo(3)))
            val a = Immich.Asset("a", "me", true, 1f, java.time.LocalDateTime.of(2024, 3, 9, 12, 0), null, "Győr", null)
            assertEquals("2024. március 9.  ·  Győr  ·  Anna", Immich.caption(a, "Anna"))
        } finally {
            Lang.set("en")
        }
        assertEquals("March 2024", Immich.monthName(Immich.Bucket("2024-03-01", 1)))
    }

    @Test
    fun searchAndFilters() {
        val none = Immich.Filters()
        assertTrue(none.isEmpty)
        val f = Immich.Filters(type = "videos", year = 2023, city = "Győr", personId = "p1", personName = "Anna", favorites = true)
        assertEquals(5, f.count)
        assertEquals("Videos only  ·  2023  ·  Győr  ·  Anna  ·  Favourites", f.describe())
        val smart = Immich.searchBody("kutya a hóban", f, albumId = "a1")
        assertEquals("kutya a hóban", smart.getString("query"))
        assertFalse(smart.has("order"))
        assertEquals("VIDEO", smart.getString("type"))
        assertEquals("2023-01-01T00:00:00.000Z", smart.getString("takenAfter"))
        assertEquals("2024-01-01T00:00:00.000Z", smart.getString("takenBefore"))
        assertEquals("a1", smart.getJSONArray("albumIds").getString(0))
        assertEquals(true, smart.getBoolean("isFavorite"))
        val meta = Immich.searchBody(" ", Immich.Filters(type = "photos"), personId = "p2")
        assertFalse(meta.has("query"))
        assertEquals("desc", meta.getString("order"))
        assertEquals("p2", meta.getJSONArray("personIds").getString(0))
        val (found, more) = Immich.searchResult(JSONObject("""{"albums":{},"assets":{"items":[
            {"id":"a","ownerId":"me","type":"IMAGE","localDateTime":"2024-03-09T12:00:00.000Z","exifInfo":{"city":"Győr","exifImageWidth":4000,"exifImageHeight":3000}},
            {"id":"b","ownerId":"anna","type":"VIDEO","duration":"0:00:10.000000"}],"nextPage":"2"}}"""))
        assertTrue(more)
        assertEquals(listOf("a", "b"), found.map { it.id })
        assertEquals("Győr", found[0].city)
        assertEquals(12, found[0].taken!!.hour)
        assertTrue(found[1].video)
        assertEquals(listOf("b"), Immich.only(found, "anna", "me").map { it.id })
        assertEquals(listOf("a"), Immich.only(found, Immich.Whose.MINE, "me").map { it.id })
        assertEquals("Győr", Immich.placeOf(" győr ", listOf("Budapest", "Győr")))
        assertNull(Immich.placeOf("kutya", listOf("Győr")))
        assertEquals(listOf("Budapest", "Győr", "Siófok"), Immich.strings(JSONArray("""["Siófok","Győr","Budapest","Győr",""]""")))
    }
}
