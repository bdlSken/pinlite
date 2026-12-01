package dev.pierf.pinlite.data.remote

import dev.pierf.pinlite.domain.model.Pin
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

class PinterestParser(private val json: Json) {

    fun parseSearchResponse(body: String): PinterestResult<PinPage> {
        return parsePageResponse(body)
    }

    fun parseRelatedResponse(body: String): PinterestResult<PinPage> {
        return parsePageResponse(body)
    }

    fun parsePinDetailResponse(body: String): PinterestResult<Pin> {
        val root = parseJsonObject(body)
            ?: return PinterestResult.Failure(PinterestError.Parse("Risposta JSON PinResource non valida"))

        val resourceResponse = root.obj("resource_response")
            ?: return PinterestResult.Failure(PinterestError.Parse("Campo resource_response mancante"))

        val dataObj = resourceResponse.obj("data")
            ?: return PinterestResult.Failure(PinterestError.NotFound("Pin non trovato"))

        val pin = mapPinObject(dataObj, allowVideoFallback = false)
            ?: return PinterestResult.Failure(
                PinterestError.NotFound("Il Pin selezionato è un video/annuncio o non ha un'immagine statica valida"),
            )
        return PinterestResult.Success(pin)
    }

    fun extractPinIdFromUrl(url: String): String? {
        return PIN_ID_REGEX.find(url)?.groupValues?.getOrNull(1)
    }

    private fun parsePageResponse(body: String): PinterestResult<PinPage> {
        val root = parseJsonObject(body)
            ?: return PinterestResult.Failure(PinterestError.Parse("Risposta JSON non valida"))

        val resourceResponse = root.obj("resource_response")
            ?: return PinterestResult.Failure(PinterestError.Parse("Campo resource_response mancante"))

        val dataElement = resourceResponse["data"]
        val rawItems: JsonArray? = when (dataElement) {
            is JsonArray -> dataElement
            is JsonObject -> dataElement.arr("results") ?: dataElement.arr("items")
            else -> null
        }

        if (rawItems == null) {
            val httpStatus = resourceResponse.int("http_status")
            if (httpStatus == 401 || httpStatus == 403) {
                return PinterestResult.Failure(
                    PinterestError.AuthRequired(httpStatus, "Sessione richiesta da Pinterest"),
                )
            }
            return PinterestResult.Failure(PinterestError.Parse("Lista risultati assente in resource_response.data"))
        }

        if (rawItems.isEmpty()) {
            val clientContext = root.obj("client_context")
            val isUnauth = clientContext?.bool("is_authenticated") == false
            val isVpnOrAnonAsn = clientContext?.bool("is_unauth_botspam_asn") == true ||
                clientContext?.bool("is_vpn") == true
            if (isUnauth && isVpnOrAnonAsn) {
                return PinterestResult.Failure(
                    PinterestError.AuthRequired(
                        httpCode = 200,
                        message = "Pinterest blocca le ricerche anonime da VPN/rete corrente. Accedi da Impostazioni o disattiva la VPN.",
                    ),
                )
            }
        }

        val pins = ArrayList<Pin>(rawItems.size)
        var filteredOut = 0

        rawItems.forEach { element ->
            val obj = element as? JsonObject
            if (obj == null) {
                filteredOut++
            } else {
                val mapped = mapPinObject(obj, allowVideoFallback = false)
                if (mapped != null) {
                    pins += mapped
                } else {
                    filteredOut++
                }
            }
        }

        val rawBookmark = resourceResponse.str("bookmark")
            ?: root.obj("resource")?.obj("options")?.arr("bookmarks")
                ?.firstOrNull()
                ?.asPrimitiveString()

        val nextBookmark = rawBookmark
            ?.trim()
            ?.takeIf { it.isNotEmpty() && it != END_BOOKMARK }

        return PinterestResult.Success(
            PinPage(
                pins = pins,
                nextBookmark = nextBookmark,
                rawResultCount = rawItems.size,
                filteredOutCount = filteredOut,
            ),
        )
    }

    private fun mapPinObject(pinObj: JsonObject, allowVideoFallback: Boolean): Pin? {
        if (!isEligibleStaticImagePin(pinObj, allowVideoFallback)) return null

        val id = pinObj.str("id")?.trim().orEmpty()
        if (id.isEmpty()) return null

        val images = pinObj.obj("images") ?: return null
        val origVariant = images.obj("orig") ?: images.obj("736x") ?: images.obj("474x")
        val thumbVariant = images.obj("474x") ?: images.obj("564x") ?: images.obj("236x") ?: origVariant

        val originalUrl = origVariant?.str("url")?.trim().orEmpty()
        val thumbUrl = thumbVariant?.str("url")?.trim().orEmpty().ifEmpty { originalUrl }
        if (originalUrl.isEmpty() || thumbUrl.isEmpty()) return null
        if (isVideoMediaUrl(originalUrl) || isVideoMediaUrl(thumbUrl)) return null

        val width = (thumbVariant?.int("width") ?: origVariant?.int("width") ?: 0)
            .takeIf { it > 0 } ?: origVariant?.int("width") ?: 0
        val height = (thumbVariant?.int("height") ?: origVariant?.int("height") ?: 0)
            .takeIf { it > 0 } ?: origVariant?.int("height") ?: 0
        if (width <= 0 || height <= 0) return null

        val title = listOf(
            pinObj.str("grid_title"),
            pinObj.str("title"),
            pinObj.str("auto_alt_text"),
            pinObj.str("description"),
        ).firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()

        val sourceUrl = pinObj.str("link")
            ?.trim()
            ?.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }

        return Pin(
            id = id,
            title = title,
            thumbnailUrl = thumbUrl,
            originalImageUrl = originalUrl,
            width = width,
            height = height,
            sourceUrl = sourceUrl,
            pinterestUrl = "https://www.pinterest.com/pin/$id/",
        )
    }

    private fun isEligibleStaticImagePin(pinObj: JsonObject, allowVideoFallback: Boolean): Boolean {
        if (pinObj.bool("is_promoted") == true) return false
        if (pinObj.hasNonNullValue("promoter")) return false
        if (pinObj.hasNonNullValue("ad_match")) return false

        val type = pinObj.str("type")?.lowercase()
        if (type == "ad" || type == "story") return false

        if (!allowVideoFallback) {
            if (pinObj.bool("is_video") == true) return false
            if (pinObj.hasNonEmptyContainer("videos")) return false
            val storyObj = pinObj.obj("story_pin_data")
            if (storyObj != null && isVideoStoryPin(storyObj)) return false

            val embedType = pinObj.obj("embed")?.str("type")?.lowercase()
            if (embedType == "video" || embedType == "gif") return false
        }

        return true
    }

    private fun isVideoStoryPin(storyData: JsonObject): Boolean {
        if ((storyData.int("total_video_duration") ?: 0) > 0) return true
        val pages = storyData.arr("pages") ?: return false
        for (pageElem in pages) {
            val pageObj = pageElem as? JsonObject ?: continue
            val blocks = pageObj.arr("blocks") ?: continue
            for (blockElem in blocks) {
                val blockObj = blockElem as? JsonObject ?: continue
                val blockType = blockObj.str("type")?.lowercase().orEmpty()
                if (blockType.contains("video")) return true
                if (blockObj.hasNonNullValue("video") || blockObj.hasNonNullValue("video_signature")) {
                    return true
                }
            }
        }
        return false
    }

    private fun isVideoMediaUrl(url: String): Boolean {
        val clean = url.substringBefore('?').lowercase()
        return clean.endsWith(".mp4") || clean.endsWith(".m3u8")
    }

    private fun parseJsonObject(body: String): JsonObject? {
        return try {
            json.parseToJsonElement(body) as? JsonObject
        } catch (_: Exception) {
            null
        }
    }

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

    private fun JsonObject.str(key: String): String? = this[key]?.asPrimitiveString()

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.hasNonNullValue(key: String): Boolean {
        val value = this[key] ?: return false
        return value !is JsonNull
    }

    private fun JsonObject.hasNonEmptyContainer(key: String): Boolean {
        return when (val value = this[key]) {
            null, is JsonNull -> false
            is JsonObject -> value.isNotEmpty()
            is JsonArray -> value.isNotEmpty()
            else -> true
        }
    }

    private fun JsonElement.asPrimitiveString(): String? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.content
    }

    private companion object {
        const val END_BOOKMARK = "-end-"
        val PIN_ID_REGEX = Regex("/pin/([A-Za-z0-9_-]+)")
    }
}
