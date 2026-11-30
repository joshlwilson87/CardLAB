package com.cardlab.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class StudioStore(context: Context) {
    private val app=context.applicationContext
    private val root=File(app.filesDir,"studio").apply{mkdirs()}
    private val projects=File(root,"projects").apply{mkdirs()}
    private val assets=File(root,"assets").apply{mkdirs()}
    private fun safeId(id:String):String=UUID.fromString(id).toString()
    suspend fun save(design:StudioDesign)=withContext(Dispatchers.IO) {
        val file=AtomicFile(File(projects,safeId(design.id)+".json"))
        val stream=file.startWrite()
        try {stream.write(design.json().toString().toByteArray(Charsets.UTF_8));file.finishWrite(stream)}
        catch(e:Exception){file.failWrite(stream);throw e}
    }
    suspend fun list():List<StudioDesign> = withContext(Dispatchers.IO) {
        projects.listFiles{f->f.extension=="json"}.orEmpty().sortedByDescending{it.lastModified()}
            .map{StudioDesign.read(JSONObject(AtomicFile(it).readFully().toString(Charsets.UTF_8)))}
    }
    suspend fun delete(id:String)=withContext(Dispatchers.IO) {
        AtomicFile(File(projects,safeId(id)+".json")).delete()
    }
    // Copy selected images into app-owned storage, so designs survive URI permission expiry.
    suspend fun importImage(uri:Uri):String=withContext(Dispatchers.IO) {
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        app.contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,bounds)}
            ?: if(bounds.outWidth<=0) throw IOException("Cannot open image") else Unit
        require(bounds.outWidth>0 && bounds.outHeight>0){"Unsupported image"}
        var sample=1
        while(maxOf(bounds.outWidth,bounds.outHeight)/sample>2400)sample*=2
        val bitmap=app.contentResolver.openInputStream(uri)?.use{
            BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply{inSampleSize=sample})
        } ?: throw IOException("Cannot decode image")
        try {
            val id=UUID.randomUUID().toString()
            val file=AtomicFile(File(assets,id+".png"))
            val stream=file.startWrite()
            try {check(bitmap.compress(Bitmap.CompressFormat.PNG,100,stream));file.finishWrite(stream)}
            catch(e:Exception){file.failWrite(stream);throw e}
            "local:"+id
        } finally {bitmap.recycle()}
    }
    suspend fun loadLocal(ref:String):Bitmap?=withContext(Dispatchers.IO) {
        if(!ref.startsWith("local:")) return@withContext null
        BitmapFactory.decodeFile(File(assets,safeId(ref.removePrefix("local:"))+".png").absolutePath)
    }
}
