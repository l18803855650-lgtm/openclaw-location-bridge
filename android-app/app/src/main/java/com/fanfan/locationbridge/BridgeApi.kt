package ai.openclaw.locationbridge

import com.google.gson.Gson
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class BridgeApi {
    private val gson = Gson()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    fun uploadLocation(config: BridgeConfig, payload: LocationUploadRequest): Result<Unit> = runCatching {
        val request = Request.Builder()
            .url(config.baseUrl.trimEnd('/') + "/api/location/update")
            .header("Authorization", "Bearer ${config.token}")
            .post(gson.toJson(payload).toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                error("upload failed: ${response.code} ${response.body?.string().orEmpty()}")
            }
        }
    }

    fun pollCommands(config: BridgeConfig): Result<List<BridgeCommand>> = runCatching {
        val url = config.baseUrl.trimEnd('/') + "/api/device/commands?device_id=${config.deviceId}"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${config.token}")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                error("poll failed: ${response.code} ${response.body?.string().orEmpty()}")
            }
            val body = response.body?.string().orEmpty()
            gson.fromJson(body, CommandsResponse::class.java).commands
        }
    }

    fun completeCommand(config: BridgeConfig, commandId: String, status: String, detail: String? = null): Result<Unit> = runCatching {
        val request = Request.Builder()
            .url(config.baseUrl.trimEnd('/') + "/api/device/commands/$commandId/complete")
            .header("Authorization", "Bearer ${config.token}")
            .post(gson.toJson(CommandCompleteRequest(status, detail)).toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                error("complete failed: ${response.code} ${response.body?.string().orEmpty()}")
            }
        }
    }
}
