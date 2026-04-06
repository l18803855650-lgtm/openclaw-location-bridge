package ai.openclaw.locationbridge

import com.google.gson.annotations.SerializedName

data class BridgeConfig(
    val baseUrl: String,
    val token: String,
    val deviceId: String,
) {
    fun isConfigured(): Boolean = baseUrl.isNotBlank() && token.isNotBlank() && deviceId.isNotBlank()
}

data class BridgeLocation(
    val lat: Double,
    val lon: Double,
    val accuracy: Float?,
    val timestamp: Long,
    val deviceId: String,
    val provider: String?,
    val source: String?,
    val isMock: Boolean?,
    val batteryPct: Float?,
    val speedMps: Float?,
    val bearing: Float?,
    val altitude: Double?,
    val address: String?,
    val note: String?,
)

data class LocationUploadRequest(
    @SerializedName("lat") val lat: Double,
    @SerializedName("lon") val lon: Double,
    @SerializedName("accuracy") val accuracy: Float?,
    @SerializedName("timestamp") val timestamp: Long,
    @SerializedName("device_id") val deviceId: String,
    @SerializedName("provider") val provider: String?,
    @SerializedName("source") val source: String?,
    @SerializedName("is_mock") val isMock: Boolean?,
    @SerializedName("battery_pct") val batteryPct: Float?,
    @SerializedName("speed_mps") val speedMps: Float?,
    @SerializedName("bearing") val bearing: Float?,
    @SerializedName("altitude") val altitude: Double?,
    @SerializedName("address") val address: String?,
    @SerializedName("note") val note: String?,
)

data class BridgeCommand(
    @SerializedName("id") val id: String,
    @SerializedName("device_id") val deviceId: String,
    @SerializedName("type") val type: String,
    @SerializedName("mode") val mode: String,
    @SerializedName("timeout_ms") val timeoutMs: Long,
    @SerializedName("min_accuracy") val minAccuracy: Float,
    @SerializedName("reason") val reason: String,
    @SerializedName("created_at_ms") val createdAtMs: Long,
)

data class CommandsResponse(
    @SerializedName("ok") val ok: Boolean,
    @SerializedName("commands") val commands: List<BridgeCommand>,
)

data class CommandCompleteRequest(
    @SerializedName("status") val status: String,
    @SerializedName("detail") val detail: String? = null,
)

data class UploadResponse(
    @SerializedName("ok") val ok: Boolean,
)
