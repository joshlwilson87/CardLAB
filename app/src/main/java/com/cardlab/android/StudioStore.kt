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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class StudioStore(context: Context) {
    companion object { private val diskLock=Mutex() }
    private val app=context.applicationContext
    private val root=File(app.filesDir,"studio").apply{mkdirs()}
    private val projects=File(root,"projects").apply{mkdirs()}
    private val assets=File(root,"assets").apply{mkdirs()}
    @Volatile var recoveryNotice:String?=null
        private set
    private fun quarantine(file:File){
        val target=File(file.parentFile,file.name+".corrupt-"+UUID.randomUUID())
        if(!file.renameTo(target))throw IOException("Cannot preserve damaged Studio file")
        recoveryNotice="A damaged Studio file was preserved separately. Other designs remain available."
    }
    private fun safeId(id:String):String=UUID.fromString(id).toString()
    suspend fun save(design:StudioDesign)=diskLock.withLock { withContext(Dispatchers.IO) {
        val file=AtomicFile(File(projects,safeId(design.id)+".json"))
        val stream=file.startWrite()
        try {stream.write(design.json().toString().toByteArray(Charsets.UTF_8));file.finishWrite(stream)}
        catch(e:Exception){file.failWrite(stream);throw e}
    }
    }
    suspend fun list():List<StudioDesign> = diskLock.withLock { withContext(Dispatchers.IO) {
        projects.listFiles{f->f.extension=="json"}.orEmpty().sortedByDescending{it.lastModified()}
            .mapNotNull{file->try{StudioDesign.read(JSONObject(AtomicFile(file).readFully().toString(Charsets.UTF_8)))}catch(e:Exception){quarantine(file);null}}
    }
    }
    suspend fun saveQueue(queue:List<StudioPrintItem>)=diskLock.withLock { withContext(Dispatchers.IO) {
        val rows=org.json.JSONArray()
        queue.forEach { rows.put(JSONObject().put("design",it.design.json()).put("back",it.back).put("copies",it.copies)) }
        val file=AtomicFile(File(root,"queue.json"))
        val stream=file.startWrite()
        try {stream.write(rows.toString().toByteArray(Charsets.UTF_8));file.finishWrite(stream)}
        catch(e:Exception){file.failWrite(stream);throw e}
    }
    }
    suspend fun loadQueue():List<StudioPrintItem> = diskLock.withLock { withContext(Dispatchers.IO) {
        val file=AtomicFile(File(root,"queue.json"))
        if(!file.baseFile.exists()) return@withContext emptyList()
        try {
        val rows=org.json.JSONArray(file.readFully().toString(Charsets.UTF_8))
        (0 until rows.length()).map { i ->
            val row=rows.getJSONObject(i)
            StudioPrintItem(StudioDesign.read(row.getJSONObject("design")),row.getBoolean("back"),row.getInt("copies"))
        }.also { require(it.sumOf{item->item.copies}<=200) }
        }catch(e:Exception){quarantine(file.baseFile);emptyList()}
    }
    }
    suspend fun delete(id:String)=diskLock.withLock { withContext(Dispatchers.IO) {
        AtomicFile(File(projects,safeId(id)+".json")).delete()
    }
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
    private fun artworkFile(ref:String):File {
        val key=java.security.MessageDigest.getInstance("SHA-256").digest(ref.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
        return File(assets,"artwork-"+key+".png")
    }
    suspend fun loadArtwork(ref:String):Bitmap?=withContext(Dispatchers.IO) {
        BitmapFactory.decodeFile(artworkFile(ref).absolutePath)
    }
    suspend fun saveArtwork(ref:String,bitmap:Bitmap)=diskLock.withLock { withContext(Dispatchers.IO) {
        val file=AtomicFile(artworkFile(ref))
        val stream=file.startWrite()
        try {check(bitmap.compress(Bitmap.CompressFormat.PNG,100,stream));file.finishWrite(stream)}
        catch(e:Exception){file.failWrite(stream);throw e}
    }
    }
    suspend fun loadLocal(ref:String):Bitmap?=withContext(Dispatchers.IO) {
        if(!ref.startsWith("local:")) return@withContext null
        BitmapFactory.decodeFile(File(assets,safeId(ref.removePrefix("local:"))+".png").absolutePath)
    }
}
