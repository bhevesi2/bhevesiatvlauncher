package hu.otthon.launcher.core

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * The photo library on the home server (Immich, https://immich.app): what its answers mean, which
 * questions to ask it, and the choices made from them. No Android and no network here: the
 * launcher's photos screens ask, this reads.
 *
 * Whose photos: the account the TV signed in with, plus the partners who share theirs with it
 * (Immich › Account › Sharing › Partner). [Whose] picks everyone, only the TV's own account, or
 * one partner; each photo knows its owner, so a screen can also say whose it is.
 */
object Immich {
    /**
     * What the TV's key may do: look and read only (no uploading, deleting or changing). Made when
     * the TV signs in with an e-mail and password; the password itself is not kept.
     */
    val PERMISSIONS = listOf(
        "asset.read", "asset.view", "asset.download", "album.read", "person.read",
        "memory.read", "partner.read", "timeline.read", "user.read", "server.about"
    )

    /** The picture sizes the server makes: a small square-ish one for cards, a big one for the screen. */
    const val SMALL = "thumbnail"
    const val BIG = "preview"

    /** The server's address as typed ("192.168.2.10:8181", "https://photos.example.com/"): with a scheme, without the API's path. */
    fun normalize(typed: String): String {
        var s = typed.trim()
        if (s.isEmpty()) return ""
        if (!s.contains("://")) s = "http://$s"
        s = s.trimEnd('/')
        if (s.endsWith("/api")) s = s.removeSuffix("/api").trimEnd('/')
        return s
    }

    /** A guess at the address: the Home Assistant server's, at the Immich add-on's usual port. */
    fun suggest(haUrl: String?): String {
        val host = haUrl?.substringAfter("://", "")?.substringBefore('/')?.substringBefore(':')?.ifBlank { null } ?: return ""
        return "http://$host:8181"
    }

    // ---------- whose photos ----------

    object Whose {
        const val ALL = "all"
        const val MINE = "mine"
    }

    /** A person with an account: the TV's own, or a partner who shares theirs. */
    data class User(val id: String, val name: String, val email: String = "")

    fun user(o: JSONObject?): User? {
        if (o == null) return null
        val id = o.optString("id", "").ifBlank { null } ?: return null
        return User(id, o.optString("name", "").ifBlank { o.optString("email", "") }, o.optString("email", ""))
    }

    fun users(a: JSONArray?): List<User> = (0 until (a?.length() ?: 0)).mapNotNull { user(a!!.optJSONObject(it)) }

    /**
     * The timeline's questions for [whose] ([Whose.ALL], [Whose.MINE] or a partner's id), [me]
     * being the TV's own account. An album or a person narrows it further.
     */
    fun timelineQuery(whose: String, me: String, albumId: String? = null, personId: String? = null): Map<String, String> {
        val q = LinkedHashMap<String, String>()
        q["order"] = "desc"
        when {
            // an album is its own: whoever put the photos in it
            albumId != null -> q["albumId"] = albumId
            personId != null -> { q["userId"] = me; q["personId"] = personId }
            whose == Whose.MINE -> q["userId"] = me
            whose == Whose.ALL -> { q["userId"] = me; q["withPartners"] = "true" }
            else -> q["userId"] = whose
        }
        if (albumId == null) q["visibility"] = "timeline"
        return q
    }

    fun query(path: String, q: Map<String, String>): String =
        if (q.isEmpty()) path else path + "?" + q.entries.joinToString("&") { (k, v) -> enc(k) + "=" + enc(v) }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** What [whose] is called on the screen: "Everyone", "Mine", or the partner's name. */
    fun whoseName(whose: String, partners: List<User>): String = when (whose) {
        Whose.ALL -> "Everyone"
        Whose.MINE -> "Mine"
        else -> partners.firstOrNull { it.id == whose }?.name ?: "Everyone"
    }

    /** A stored choice that no longer fits (the partner stopped sharing): everyone. */
    fun validWhose(whose: String?, partners: List<User>): String = when {
        whose == null || whose.isBlank() -> Whose.ALL
        whose == Whose.ALL || whose == Whose.MINE -> whose
        partners.any { it.id == whose } -> whose
        else -> Whose.ALL
    }

    // ---------- the timeline ----------

    /** A month of the timeline: its first day ("2024-03-01") and how many photos and videos it holds. */
    data class Bucket(val key: String, val count: Int) {
        val date: LocalDate? get() = try { LocalDate.parse(key.take(10)) } catch (e: Exception) { null }
        val year: Int get() = date?.year ?: 0
        val month: Int get() = date?.monthValue ?: 0
    }

    fun buckets(a: JSONArray?): List<Bucket> = (0 until (a?.length() ?: 0)).mapNotNull { i ->
        val o = a!!.optJSONObject(i) ?: return@mapNotNull null
        val key = o.optString("timeBucket", "").ifBlank { null } ?: return@mapNotNull null
        Bucket(key, o.optInt("count", 0)).takeIf { it.count > 0 && it.date != null }
    }

    /** A photo or a video. [taken]: when it was taken, in the time of the place it was taken. */
    data class Asset(
        val id: String,
        val owner: String,
        val image: Boolean,
        /** Width / height. */
        val ratio: Float,
        val taken: LocalDateTime?,
        /** A video's length ("0:01:12.000000"); null for a photo. */
        val duration: String?,
        val city: String?,
        val country: String?,
        val favorite: Boolean = false
    ) {
        val video: Boolean get() = !image
        val place: String? get() = listOfNotNull(city, country).joinToString(", ").ifBlank { null }
        /** The length as the screen shows it: "1:12". */
        val length: String? get() = duration?.let { clock(it) }
    }

    /** "0:01:12.000000" → "1:12"; "1:02:03.5" → "1:02:03". */
    fun clock(d: String): String? {
        val p = d.substringBefore('.').split(':').mapNotNull { it.toIntOrNull() }
        if (p.size != 3) return null
        val (h, m, s) = p
        if (h == 0 && m == 0 && s == 0) return null
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    /**
     * A month's photos: the server sends them as columns (all the ids, all the owners, …), this
     * makes rows of them. Trashed ones are left out; a column the server leaves out reads as empty.
     */
    fun bucketAssets(o: JSONObject?): List<Asset> {
        if (o == null) return emptyList()
        val ids = o.optJSONArray("id") ?: return emptyList()
        fun col(name: String) = o.optJSONArray(name)
        val owner = col("ownerId"); val image = col("isImage"); val ratio = col("ratio")
        val created = col("fileCreatedAt"); val offset = col("localOffsetHours"); val duration = col("duration")
        val city = col("city"); val country = col("country"); val trashed = col("isTrashed"); val fav = col("isFavorite")
        fun str(a: JSONArray?, i: Int) = if (a == null || a.isNull(i)) null else a.optString(i, "").ifBlank { null }
        val out = ArrayList<Asset>(ids.length())
        for (i in 0 until ids.length()) {
            val id = str(ids, i) ?: continue
            if (trashed?.optBoolean(i, false) == true) continue
            val img = image?.optBoolean(i, true) ?: true
            out.add(Asset(
                id = id,
                owner = str(owner, i) ?: "",
                image = img,
                ratio = (ratio?.optDouble(i, 1.0) ?: 1.0).toFloat().takeIf { it > 0.05f && it < 20f } ?: 1f,
                taken = local(str(created, i), if (offset == null || offset.isNull(i)) 0.0 else offset.optDouble(i, 0.0)),
                duration = if (img) null else str(duration, i),
                city = str(city, i),
                country = str(country, i),
                favorite = fav?.optBoolean(i, false) ?: false
            ))
        }
        return out
    }

    /** One photo as the search and memories answers give it (a whole object, not columns). */
    fun asset(o: JSONObject?): Asset? {
        if (o == null) return null
        val id = o.optString("id", "").ifBlank { null } ?: return null
        if (o.optBoolean("isTrashed", false)) return null
        val image = o.optString("type", "IMAGE") != "VIDEO"
        val w = o.optJSONObject("exifInfo")?.optDouble("exifImageWidth", 0.0) ?: 0.0
        val h = o.optJSONObject("exifInfo")?.optDouble("exifImageHeight", 0.0) ?: 0.0
        val local = o.optString("localDateTime", "").ifBlank { null }
        val taken = try { local?.let { LocalDateTime.ofInstant(Instant.parse(it), ZoneOffset.UTC) } } catch (e: Exception) { null }
        val exif = o.optJSONObject("exifInfo")
        return Asset(
            id = id, owner = o.optString("ownerId", ""), image = image,
            ratio = if (w > 0 && h > 0) (w / h).toFloat() else 1f,
            taken = taken,
            duration = if (image) null else o.optString("duration", "").ifBlank { null },
            city = exif?.optString("city", "")?.ifBlank { null },
            country = exif?.optString("country", "")?.ifBlank { null },
            favorite = o.optBoolean("isFavorite", false)
        )
    }

    fun assets(a: JSONArray?): List<Asset> = (0 until (a?.length() ?: 0)).mapNotNull { asset(a!!.optJSONObject(it)) }

    /** The moment in UTC plus the place's offset: the clock time where it was taken. */
    fun local(utc: String?, offsetHours: Double): LocalDateTime? {
        if (utc == null) return null
        return try {
            val i = Instant.parse(utc)
            LocalDateTime.ofInstant(i.plusSeconds((offsetHours * 3600).toLong()), ZoneOffset.UTC)
        } catch (e: Exception) { null }
    }

    // ---------- on this day ----------

    /**
     * The months to look in for "On this day": this month in each earlier year the library has
     * photos from, newest first.
     */
    fun onThisDayBuckets(all: List<Bucket>, today: LocalDate): List<Bucket> =
        all.filter { it.month == today.monthValue && it.year < today.year }.sortedByDescending { it.year }

    /** The photos taken on [today]'s day and month in earlier years, by how many years ago (1, 2, …). */
    fun onThisDay(assets: List<Asset>, today: LocalDate): Map<Int, List<Asset>> =
        assets.filter { a ->
            val t = a.taken ?: return@filter false
            t.monthValue == today.monthValue && t.dayOfMonth == today.dayOfMonth && t.year < today.year
        }.groupBy { today.year - it.taken!!.year }.toSortedMap()

    // ---------- albums and people ----------

    data class Album(val id: String, val name: String, val cover: String?, val count: Int, val shared: Boolean, val owner: String, val start: LocalDate?, val end: LocalDate?)

    fun albums(a: JSONArray?): List<Album> = (0 until (a?.length() ?: 0)).mapNotNull { i ->
        val o = a!!.optJSONObject(i) ?: return@mapNotNull null
        val id = o.optString("id", "").ifBlank { null } ?: return@mapNotNull null
        fun day(k: String) = try { o.optString(k, "").ifBlank { null }?.let { LocalDate.parse(it.take(10)) } } catch (e: Exception) { null }
        Album(id, o.optString("albumName", "").ifBlank { "Album" },
            if (o.isNull("albumThumbnailAssetId")) null else o.optString("albumThumbnailAssetId", "").ifBlank { null },
            o.optInt("assetCount", 0), o.optBoolean("shared", false),
            o.optJSONObject("owner")?.optString("id", "") ?: o.optString("ownerId", ""),
            day("startDate"), day("endDate"))
    }.filter { it.count > 0 }.sortedByDescending { it.end ?: it.start ?: LocalDate.MIN }

    data class Person(val id: String, val name: String)

    /** The named people (unnamed faces are many and say nothing on a TV), hidden ones left out. */
    fun people(o: JSONObject?): List<Person> {
        val a = o?.optJSONArray("people") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val p = a.optJSONObject(i) ?: return@mapNotNull null
            if (p.optBoolean("isHidden", false)) return@mapNotNull null
            val name = p.optString("name", "").trim().ifBlank { null } ?: return@mapNotNull null
            Person(p.optString("id", "").ifBlank { null } ?: return@mapNotNull null, name)
        }
    }

    // ---------- search and filters ----------

    /** What the photos are narrowed to: photos or videos, a year, a place, a person, favourites. */
    data class Filters(
        /** "all", "photos" or "videos". */
        val type: String = "all",
        val year: Int? = null,
        val city: String? = null,
        val personId: String? = null,
        val personName: String? = null,
        val favorites: Boolean = false
    ) {
        val isEmpty: Boolean get() = type == "all" && year == null && city == null && personId == null && !favorites
        val count: Int get() = listOf(type != "all", year != null, city != null, personId != null, favorites).count { it }

        /** "Videos · 2023 · Győr · Anna · Favourites", each part in the screen's language. */
        fun describe(): String = listOfNotNull(
            when (type) { "photos" -> Lang.tr("Photos only"); "videos" -> Lang.tr("Videos only"); else -> null },
            year?.toString(), city, personName, if (favorites) Lang.tr("Favourites") else null
        ).joinToString("  ·  ")
    }

    /**
     * The question for a search: [query] in words (smart search, by what is in the photo), or with
     * no words only the filters (the newest first). An album or a person narrows it further.
     */
    fun searchBody(query: String, f: Filters, albumId: String? = null, personId: String? = null, size: Int = 200, page: Int = 1): JSONObject {
        val o = JSONObject()
        if (query.isNotBlank()) o.put("query", query.trim()) else o.put("order", "desc")
        o.put("size", size).put("page", page).put("withExif", true)
        when (f.type) { "photos" -> o.put("type", "IMAGE"); "videos" -> o.put("type", "VIDEO") }
        f.year?.let { y ->
            o.put("takenAfter", "%04d-01-01T00:00:00.000Z".format(y))
            o.put("takenBefore", "%04d-01-01T00:00:00.000Z".format(y + 1))
        }
        f.city?.let { o.put("city", it) }
        val people = listOfNotNull(f.personId, personId).distinct()
        if (people.isNotEmpty()) o.put("personIds", JSONArray(people))
        if (f.favorites) o.put("isFavorite", true)
        albumId?.let { o.put("albumIds", JSONArray(listOf(it))) }
        return o
    }

    /** A search's photos and whether there are more of them. */
    fun searchResult(o: JSONObject?): Pair<List<Asset>, Boolean> {
        val a = o?.optJSONObject("assets") ?: return emptyList<Asset>() to false
        val more = !a.isNull("nextPage") && a.optString("nextPage", "").isNotBlank()
        return assets(a.optJSONArray("items")) to more
    }

    /** Only [whose]'s photos of a search (searches answer with everyone's), [me] being the TV's account. */
    fun only(list: List<Asset>, whose: String, me: String?): List<Asset> = when (whose) {
        Whose.ALL -> list
        Whose.MINE -> if (me == null) list else list.filter { it.owner == me }
        else -> list.filter { it.owner == whose }
    }

    /** Words that are just a place the library knows ("balaton", "Győr") search by that place. */
    fun placeOf(query: String, places: List<String>): String? {
        val q = query.trim()
        if (q.isEmpty()) return null
        return places.firstOrNull { it.equals(q, ignoreCase = true) }
    }

    fun strings(a: JSONArray?): List<String> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optString(it, "").trim().ifBlank { null } }.distinct().sortedWith(compareBy(java.text.Collator.getInstance(Lang.locale)) { it })

    // ---------- the slideshow ----------

    object Order {
        const val SHUFFLE = "shuffle"
        const val NEWEST = "newest"
        const val OLDEST = "oldest"
        val ALL = listOf(SHUFFLE, NEWEST, OLDEST)
    }

    /** The slideshow's photos in [order]; videos left out unless [videos]. [seed] makes a shuffle repeatable. */
    fun slideshow(list: List<Asset>, order: String, videos: Boolean, seed: Long): List<Asset> {
        val chosen = if (videos) list else list.filter { it.image }
        return when (order) {
            Order.NEWEST -> chosen.sortedByDescending { it.taken }
            Order.OLDEST -> chosen.sortedBy { it.taken }
            else -> chosen.shuffled(java.util.Random(seed))
        }
    }

    /** What a photo says about itself on the screen: date, place, and whose it is when there is more than one person. */
    fun caption(a: Asset, ownerName: String?): String {
        val parts = ArrayList<String>()
        a.taken?.let { parts.add(Lang.dtf("MMMM d, yyyy").format(it)) }
        a.place?.let { parts.add(it) }
        ownerName?.let { parts.add(it) }
        return parts.joinToString("  ·  ")
    }

    /** A month's name for a row: "March 2024". */
    fun monthName(b: Bucket): String = b.date?.let { Lang.dtf("MMMM yyyy").format(it).replaceFirstChar { c -> c.uppercase(Lang.locale) } } ?: b.key

    /** "1 year ago", "3 years ago". */
    fun yearsAgo(n: Int): String = if (n == 1) "1 year ago" else "$n years ago"
}
