package dev.pierf.pinlite.domain.model

data class PinCollection(
    val id: String,
    val name: String,
    val createdAt: Long,
) {
    val isDefault: Boolean
        get() = id == DEFAULT_ID

    companion object {
        const val DEFAULT_ID = "default"
        const val DEFAULT_NAME = "Generale"
    }
}
