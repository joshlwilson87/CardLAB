package com.cardlab.android

import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

/** CardLAB backend contract, not direct Canva endpoints. */
class CanvaGateway(endpoint:String,private val session:()->String,private val http:OkHttpClient=OkHttpClient.Builder().callTimeout(45, java.util.concurrent.TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()){
    private val base=endpoint.toHttpUrl().also{require(it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.query==null && it.fragment==null)}
    data class Design(val id:String,val editUrl:String)
    private suspend fun <T> execute(request: Request, read: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(IOException("Could not reach Canva gateway"))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val value = response.use { read(it) }
                        if (continuation.isActive) continuation.resume(value)
                    } catch (error: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                }
            })
        }
    private suspend fun call(vararg segments:String,body:JSONObject?=null,query:Map<String,String> = emptyMap(),auth:Boolean = true):JSONObject {
        val url=base.newBuilder().apply{segments.forEach{addPathSegment(it)};query.forEach{(name,value)->addQueryParameter(name,value)}}.build()
        val request=Request.Builder().url(url).apply{
            if (auth) header("Authorization", "Bearer " + session().also { require(it.isNotBlank()) })
            if(body!=null)post(body.toString().toRequestBody("application/json".toMediaType()))
        }.build()
        return execute(request){r->
            if(!r.isSuccessful){
                val length=4096L
                val reason=runCatching{JSONObject(r.peekBody(length).string()).optString("error")}.getOrNull()
                throw CanvaGatewayError(r.code,reason)
            }
            val source=r.body?.source() ?: throw IOException("Empty gateway response")
            if(source.request(262145))throw IOException("Gateway response too large")
            JSONObject(source.readUtf8())
        }
    }
    internal suspend fun sharedMetadataEnabled(): Boolean =
        call("metadata", "youtube", "status").getBoolean("enabled")

    internal suspend fun searchSharedMetadata(query: String): JSONObject =
        call("metadata", "youtube", "search", body = JSONObject().put("query", query.take(200)))

    data class Authorization(val url: String, val automatic: Boolean)
    suspend fun beginAuthorization(attempt: String): Authorization {
        val result = call("oauth", "begin", body = JSONObject().put("attempt", attempt))
        return Authorization(authorizationUrl(result), result.optBoolean("automatic"))
    }

    suspend fun claimAuthorization(attempt: String): Boolean =
        call("oauth", "claim", body = JSONObject().put("attempt", attempt)).getBoolean("connected")

    private fun authorizationUrl(result: JSONObject): String {
        val url = result.getString("url").toHttpUrl()
        require(url.isHttps && url.host == "www.canva.com" && url.port == 443 && url.username.isEmpty() &&
            url.password.isEmpty() && url.encodedPath == "/api/oauth/authorize")
        return url.toString()
    }

    internal data class ConnectionStatus(val connected: Boolean, val publicAccount: Boolean, val templates: Boolean?)
    internal suspend fun connectionStatus(): ConnectionStatus? = try {
        val status = call("session", "status")
        ConnectionStatus(status.getBoolean("connected"), status.optBoolean("public"),
            if (status.has("templates")) status.getBoolean("templates") else null)
    } catch (error: CanvaGatewayError) {
        if (error.code == 404) null else throw error
    }

    suspend fun connected(): Boolean? = connectionStatus()?.connected

    internal data class Enrollment(val id: String, val url: String)
    internal suspend fun enrollmentEnabled(): Boolean =
        call("enrollment", "status", auth = false).getBoolean("enabled")

    internal suspend fun startEnrollment(challenge: String, templates: Boolean): Enrollment {
        val result = call("enrollment", "begin", auth = false,
            body = JSONObject().put("challenge", challenge).put("templates", templates))
        return Enrollment(result.getString("id"), authorizationUrl(result))
    }

    internal suspend fun claimEnrollment(pending: StudioCanvaEnrollmentState): Boolean =
        call("enrollment", "claim", auth = false, body = JSONObject().put("id", pending.id).put("proof", pending.proof))
            .getBoolean("connected")

    internal data class Device(val id: String, val createdAt: Long, val current: Boolean)
    internal suspend fun devices(): List<Device> {
        val entries = call("account", "devices").getJSONArray("devices")
        return List(entries.length()) { index ->
            val device = entries.getJSONObject(index)
            Device(device.getString("id"), device.getLong("createdAt"), device.getBoolean("current"))
        }
    }

    internal suspend fun revokeDevice(id: String): Boolean =
        call("account", "devices", "revoke", body = JSONObject().put("id", id)).getBoolean("current")

    internal suspend fun deleteAccount(): Boolean =
        call("account", "delete", body = JSONObject().put("confirmed", true)).getBoolean("canvaRevoked")

    suspend fun completeAuthorization(ticket:String){
        require(ticket.matches(Regex("[A-Za-z0-9_-]{43}"))){"Invalid connection ticket"}
        check(call("oauth","complete",body=JSONObject().put("ticket",ticket)).getBoolean("connected"))
    }
    suspend fun create(title:String,dimensions:CardDimensions,assetId:String?=null):Design{
        val p=CanvaGeometry.pixels(dimensions)
        val result=call("designs",body=JSONObject().put("title",title.take(255)).put("width",p.width).put("height",p.height).put("assetId",assetId ?: JSONObject.NULL))
        return readDesign(result)
    }

    data class Template(val id: String, val title: String)
    data class TemplatePage(val items: List<Template>, val continuation: String?)
    suspend fun templateAcceptsCover(id: String): Boolean =
        call("templates", "fields", query = mapOf("id" to id)).getBoolean("coverField")

    suspend fun templates(search: String, continuation: String? = null): TemplatePage {
        val query = buildMap {
            if (search.isNotBlank()) put("query", search.take(200))
            if (continuation != null) put("continuation", continuation)
        }
        val result = call("templates", query = query)
        val items = result.getJSONArray("items")
        return TemplatePage(
            List(items.length()) { index ->
                val item = items.getJSONObject(index)
                Template(item.getString("id"), item.getString("title"))
            },
            if (result.isNull("continuation")) null else result.getString("continuation")
        )
    }

    suspend fun startAutofill(
        templateId: String, title: String, playlistTitle: String, dimensions: CardDimensions, cover: String?
    ): String {
        val pixels = CanvaGeometry.pixels(dimensions)
        val result = call("autofills", body = JSONObject()
            .put("templateId", templateId).put("title", title.take(255))
            .put("playlistTitle", playlistTitle.take(255))
            .put("width", pixels.width).put("height", pixels.height).put("cover", cover))
        return result.getString("jobId")
    }

    // A timeout leaves the gateway job available for a later resume.
    suspend fun awaitAutofill(jobId: String): Design? {
        repeat(30) {
            val result = call("autofills", jobId)
            when (result.getString("status")) {
                "success" -> return readDesign(result.getJSONObject("design"))
                "failed" -> throw CanvaAutofillFailed(result.getString("reason"))
                "in_progress" -> delay(2000)
                else -> throw IOException("Unknown autofill status")
            }
        }
        return null
    }

    suspend fun editor(designId: String): String =
        editorUrl(call("designs", designId, "editor").getString("editUrl"))

    internal data class ReturnLaunch(val id: String, val editUrl: String, val expires: Long)
    internal data class ReturnStatus(val ready: Boolean, val projectId: String, val back: Boolean, val designId: String)

    internal suspend fun beginReturn(designId: String, projectId: String, back: Boolean, attempt: String): ReturnLaunch {
        val result = call("designs", designId, "return",
            body = JSONObject().put("projectId", projectId).put("back", back).put("attempt", attempt))
        return ReturnLaunch(result.getString("id"), editorUrl(result.getString("editUrl")), result.getLong("expires"))
    }

    internal suspend fun returnStatus(id: String, attempt: String): ReturnStatus {
        val result = call("returns", "status", body = JSONObject().put("id", id).put("attempt", attempt))
        return ReturnStatus(result.getBoolean("ready"), result.getString("projectId"),
            result.getBoolean("back"), result.getString("designId"))
    }

    private fun readDesign(result: JSONObject) =
        Design(result.getString("id"), editorUrl(result.getString("editUrl")))

    private fun editorUrl(value: String): String {
        val url = value.toHttpUrl()
        require(url.isHttps && url.host == "www.canva.com" && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty())
        return url.toString()
    }

    suspend fun download(downloadId:String,dimensions:CardDimensions):ByteArray {
        val url=base.newBuilder().addPathSegment("downloads").addPathSegment(downloadId).build()
        val token=session();require(token.isNotBlank())
        val request=Request.Builder().url(url).header("Authorization","Bearer "+token).build()
        return execute(request){r->
            if(!r.isSuccessful)throw CanvaGatewayError(r.code)
            val body=r.body ?: throw IOException("Empty artwork")
            if(body.contentType()?.let{it.type=="image" && it.subtype=="png"}!=true)throw IOException("Expected PNG artwork")
            val source=body.source()
            if(source.request(25L*1024*1024+1))throw IOException("Artwork exceeds 25 MiB")
            val bytes=source.readByteArray()
            val signature=byteArrayOf(137.toByte(),80,78,71,13,10,26,10)
            if(bytes.size<24 || !bytes.copyOfRange(0,8).contentEquals(signature))throw IOException("Invalid PNG")
            val options=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
            android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
            if(!CanvaGeometry.matches(dimensions,options.outWidth,options.outHeight) || options.outWidth>8000 || options.outHeight>8000 || options.outWidth.toLong()*options.outHeight>25000000)throw CanvaExportFailed("size_mismatch")
            bytes
        }
    }
    suspend fun startExport(designId: String): String =
        call("designs", designId, "exports", body = JSONObject().put("format", "png")).getString("jobId")

    suspend fun awaitExport(job: String, onStatus: (String) -> Unit = {}): String {
        repeat(60){
            val result=call("exports",job)
            when(result.getString("status")){
                "success"->return result.getString("downloadId")
                "failed"->throw CanvaExportFailed(result.optString("reason"))
                "pending","in_progress"->{onStatus("Waiting for Canva to export artwork…");delay(2000)}
                else->throw IOException("Unknown export status")
            }
        }
        throw IOException("Canva export still processing; retry later")
    }
}

internal class CanvaExportFailed(val reason: String) : IOException("Canva export failed")

internal class CanvaAutofillFailed(val reason: String) : IOException("Canva autofill failed")

internal class CanvaGatewayError(val code: Int, val reason: String? = null) : IOException("Canva gateway request rejected")
