package com.cardlab.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

/** CardLAB backend contract, not direct Canva endpoints. */
class CanvaGateway(endpoint:String,private val session:()->String,private val http:OkHttpClient=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()){
    private val base=endpoint.toHttpUrl().also{require(it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.query==null && it.fragment==null)}
    data class Design(val id:String,val editUrl:String)
    private suspend fun call(vararg segments:String,body:JSONObject?=null):JSONObject=withContext(Dispatchers.IO){
        val url=base.newBuilder().apply{segments.forEach{addPathSegment(it)}}.build()
        val token=session();require(token.isNotBlank())
        val request=Request.Builder().url(url).header("Authorization","Bearer "+token).apply{
            if(body!=null)post(body.toString().toRequestBody("application/json".toMediaType()))
        }.build()
        http.newCall(request).execute().use{r->
            if(!r.isSuccessful)throw IOException("Canva gateway HTTP "+r.code)
            val source=r.body?.source() ?: throw IOException("Empty gateway response")
            if(source.request(262145))throw IOException("Gateway response too large")
            JSONObject(source.readUtf8())
        }
    }
    suspend fun create(title:String,dimensions:CardDimensions,assetId:String?=null):Design{
        val p=CanvaGeometry.pixels(dimensions)
        val result=call("designs",body=JSONObject().put("title",title.take(255)).put("width",p.width).put("height",p.height).put("assetId",assetId ?: JSONObject.NULL))
        val url=result.getString("editUrl").toHttpUrl()
        require(url.isHttps && (url.host=="canva.com" || url.host.endsWith(".canva.com")) && url.username.isEmpty() && url.password.isEmpty())
        return Design(result.getString("id"),url.toString())
    }
    suspend fun export(designId:String):String{
        val job=call("designs",designId,"exports",body=JSONObject().put("format","png")).getString("jobId")
        repeat(60){
            val result=call("exports",job)
            when(result.getString("status")){
                "success"->return result.getString("downloadId")
                "failed"->throw IOException("Canva export failed")
                "pending","in_progress"->delay(2000)
                else->throw IOException("Unknown export status")
            }
        }
        throw IOException("Canva export still processing; retry later")
    }
}
