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
    private suspend fun call(vararg segments:String,body:JSONObject?=null):JSONObject {
        val url=base.newBuilder().apply{segments.forEach{addPathSegment(it)}}.build()
        val token=session();require(token.isNotBlank())
        val request=Request.Builder().url(url).header("Authorization","Bearer "+token).apply{
            if(body!=null)post(body.toString().toRequestBody("application/json".toMediaType()))
        }.build()
        return execute(request){r->
            if(!r.isSuccessful)throw CanvaGatewayError(r.code)
            val source=r.body?.source() ?: throw IOException("Empty gateway response")
            if(source.request(262145))throw IOException("Gateway response too large")
            JSONObject(source.readUtf8())
        }
    }
    data class Authorization(val url: String, val automatic: Boolean)
    suspend fun beginAuthorization(attempt: String): Authorization {
        val result = call("oauth", "begin", body = JSONObject().put("attempt", attempt))
        val url = result.getString("url").toHttpUrl()
        require(url.isHttps && url.host=="www.canva.com" && url.username.isEmpty() && url.password.isEmpty() && url.encodedPath=="/api/oauth/authorize")
        return Authorization(url.toString(), result.optBoolean("automatic"))
    }

    suspend fun claimAuthorization(attempt: String): Boolean =
        call("oauth", "claim", body = JSONObject().put("attempt", attempt)).getBoolean("connected")

    suspend fun connected(): Boolean? = try {
        call("session", "status").getBoolean("connected")
    } catch (error: CanvaGatewayError) {
        if (error.code == 404) null else throw error
    }

    suspend fun completeAuthorization(ticket:String){
        require(ticket.matches(Regex("[A-Za-z0-9_-]{43}"))){"Invalid connection ticket"}
        check(call("oauth","complete",body=JSONObject().put("ticket",ticket)).getBoolean("connected"))
    }
    suspend fun create(title:String,dimensions:CardDimensions,assetId:String?=null):Design{
        val p=CanvaGeometry.pixels(dimensions)
        val result=call("designs",body=JSONObject().put("title",title.take(255)).put("width",p.width).put("height",p.height).put("assetId",assetId ?: JSONObject.NULL))
        val url=result.getString("editUrl").toHttpUrl()
        require(url.isHttps && (url.host=="canva.com" || url.host.endsWith(".canva.com")) && url.username.isEmpty() && url.password.isEmpty())
        return Design(result.getString("id"),url.toString())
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
            if(!CanvaGeometry.matches(dimensions,options.outWidth,options.outHeight) || options.outWidth>8000 || options.outHeight>8000 || options.outWidth.toLong()*options.outHeight>25000000)throw IOException("Artwork dimensions do not match card")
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
                "failed"->throw CanvaExportFailed()
                "pending","in_progress"->{onStatus("Waiting for Canva to export artwork…");delay(2000)}
                else->throw IOException("Unknown export status")
            }
        }
        throw IOException("Canva export still processing; retry later")
    }
}

internal class CanvaExportFailed : IOException("Canva export failed")

internal class CanvaGatewayError(val code: Int) : IOException("Canva gateway request rejected")
