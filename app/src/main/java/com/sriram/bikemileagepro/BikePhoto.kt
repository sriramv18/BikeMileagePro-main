package com.sriram.bikemileagepro

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.text.Html
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

internal data class BikePhoto(
    val bitmap: Bitmap,
    val sourceUrl: String,
    val credit: String
)

internal object BikePhotos {
    private const val WIKIPEDIA = "en.wikipedia.org"
    private const val COMMONS = "commons.wikimedia.org"
    private val cache = LruCache<String, BikePhoto>(6)

    @Throws(IOException::class)
    suspend fun find(model: String): BikePhoto? = withContext(Dispatchers.IO) {
        val key = model.lowercase(Locale.ROOT)
        cache.get(key)?.let { return@withContext it }

        val search = "generator=search&gsrsearch=${encode(model)}&gsrlimit=10"
        val wikipedia = query(WIKIPEDIA, "$search&prop=pageimages&piprop=name&pilicense=free")
        val articleImages = matches(wikipedia, model).mapNotNull { page ->
            page.optString("pageimage").takeIf { it.isNotBlank() }?.let { "File:$it" }
        }
        val articlePhotos = if (articleImages.isEmpty()) emptyList() else {
            query(COMMONS, "titles=${encode(articleImages.joinToString("|"))}&$IMAGE_INFO")
                .let { pages ->
                    articleImages.mapNotNull { title ->
                        pages.firstOrNull { it.optString("title") == title.replace('_', ' ') }
                    }
                }
        }
        val image = articlePhotos.firstNotNullOfOrNull(::imageInfo)
            ?: matches(query(COMMONS, "$search&gsrnamespace=6&$IMAGE_INFO"), model)
                .firstNotNullOfOrNull(::imageInfo)
            ?: return@withContext null

        val bitmap = get(image.thumbnailUrl) { connection ->
            connection.inputStream.use { BitmapFactory.decodeStream(it) }
        } ?: throw IOException("Could not decode the bike image.")
        BikePhoto(bitmap, image.sourceUrl, image.credit).also { cache.put(key, it) }
    }

    private const val IMAGE_INFO = "prop=imageinfo&iiprop=url%7Cmime%7Cextmetadata&iiurlwidth=640"

    private data class ImageInfo(val thumbnailUrl: String, val sourceUrl: String, val credit: String)

    private fun imageInfo(page: JSONObject): ImageInfo? {
        val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: return null
        if (info.optString("mime") !in setOf("image/jpeg", "image/png", "image/webp")) return null
        val thumbnail = info.optString("thumburl")
        val source = info.optString("descriptionurl")
        val validThumbnail = thumbnail.startsWith("https://upload.wikimedia.org/") ||
            thumbnail.startsWith("https://thumb.wikimedia.org/")
        if (!validThumbnail || !source.startsWith("https://commons.wikimedia.org/")) return null
        val metadata = info.optJSONObject("extmetadata")
        val author = metadata?.optJSONObject("Artist")?.optString("value")?.let {
            Html.fromHtml(it, Html.FROM_HTML_MODE_COMPACT).toString().trim()
        }.orEmpty()
        val license = metadata?.optJSONObject("LicenseShortName")?.optString("value").orEmpty()
        return ImageInfo(thumbnail, source, listOf(author, license).filter { it.isNotBlank() }.joinToString(" · "))
    }

    private fun matches(pages: List<JSONObject>, model: String): List<JSONObject> =
        pages.filter { bikeModelMatches(model, it.optString("title")) }
            .sortedWith(compareBy({ modelTokens(it.optString("title")).size }, { it.optInt("index", Int.MAX_VALUE) }))

    private fun query(host: String, parameters: String): List<JSONObject> = get(
        "https://$host/w/api.php?action=query&format=json&formatversion=2&$parameters"
    ) { connection ->
        val body = connection.inputStream.bufferedReader().use { it.readText() }
        val result = try {
            JSONObject(body)
        } catch (error: org.json.JSONException) {
            throw IOException("Invalid Wikimedia response.", error)
        }
        if (result.has("error")) throw IOException("Wikimedia image lookup failed.")
        val pages = result.optJSONObject("query")?.optJSONArray("pages") ?: JSONArray()
        (0 until pages.length()).mapNotNull(pages::optJSONObject)
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun <T> get(url: String, read: (HttpURLConnection) -> T): T {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 6000
        connection.readTimeout = 8000
        connection.setRequestProperty("User-Agent", "BikeMileagePro/1.0.6 (Android motorcycle mileage tracker)")
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("Wikimedia returned HTTP ${connection.responseCode}.")
            }
            read(connection)
        } finally {
            connection.disconnect()
        }
    }
}

private val modelTokenPattern = Regex("""\p{L}+|\p{N}+""")

private fun modelTokens(name: String): List<String> =
    modelTokenPattern.findAll((if (name.startsWith("File:")) name.removePrefix("File:").substringBeforeLast('.') else name)
        .replace("'", "").replace("’", "").lowercase(Locale.ROOT))
        .map { it.value }.toList()

internal fun bikeModelMatches(model: String, title: String): Boolean {
    val expected = modelTokens(model)
    if (expected.size < 2) return false
    val candidate = modelTokens(title).toMutableList()
    return expected.all(candidate::remove)
}
