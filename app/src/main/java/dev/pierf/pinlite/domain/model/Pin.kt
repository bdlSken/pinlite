package dev.pierf.pinlite.domain.model

data class Pin(
    val id: String,
    val title: String,
    val thumbnailUrl: String,
    val originalImageUrl: String,
    val width: Int,
    val height: Int,
    val sourceUrl: String? = null,
    val pinterestUrl: String? = null,
    val isSaved: Boolean = false,
    val collectionId: String = PinCollection.DEFAULT_ID,
    val collectionName: String = PinCollection.DEFAULT_NAME,
    val notes: String = "",
    val tags: String = "",
    val savedAt: Long? = null,
) {
    val aspectRatio: Float
        get() = if (width > 0 && height > 0) {
            (width.toFloat() / height.toFloat()).coerceIn(0.4f, 2.5f)
        } else {
            0.75f
        }
}
