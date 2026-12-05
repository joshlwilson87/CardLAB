package com.cardlab.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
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
    companion object { private val deletedProjects = mutableSetOf<String>()
        private val diskLock=Mutex() }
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
    private fun projectFile(id: String) = AtomicFile(File(projects, safeId(id) + ".json"))

    private fun writeDesign(design: StudioDesign) {
        val file = projectFile(design.id)
        val stream = file.startWrite()
        try {
            stream.write(design.json().toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }

    suspend fun save(design: StudioDesign) = diskLock.withLock { withContext(Dispatchers.IO) {
        if (design.id !in deletedProjects) writeDesign(design)
    } }

    suspend fun rename(id: String, title: String) = diskLock.withLock { withContext(Dispatchers.IO) {
        val file = projectFile(id)
        if (id !in deletedProjects && file.baseFile.exists()) {
            val current = StudioDesign.read(JSONObject(file.readFully().toString(Charsets.UTF_8)))
            writeDesign(current.copy(title = title))
        }
    } }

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
        projectFile(id).delete()
        deletedProjects.add(id)
    }
    }
    // Only invoke from the library, with no active editor or print export.
    // Fail closed on recovery files: they may contain references worth preserving.
    suspend fun cleanUnusedArtwork():Int=diskLock.withLock { withContext(Dispatchers.IO){
        val files=projects.listFiles() ?: throw IOException("Cannot inspect projects")
        require(files.all{it.extension=="json"}){"Resolve recovered projects before cleaning artwork"}
        require(root.listFiles()?.none{it.name.startsWith("queue.json.")}==true){"Resolve recovered print queue before cleaning artwork"}
        val used=mutableSetOf<String>()
        fun retain(design:StudioDesign){
            (design.layers+design.backLayers.orEmpty()).mapNotNull{it.imageRef}.forEach{ref->
                if(ref.startsWith("local:"))used.add(safeId(ref.removePrefix("local:"))+".png")
                else if(ref.startsWith("https://"))used.add(artworkFile(ref).name)
            }
        }
        files.forEach{retain(StudioDesign.read(JSONObject(AtomicFile(it).readFully().toString(Charsets.UTF_8))))}
        val queue=File(root,"queue.json")
        if(queue.exists()){
            val rows=org.json.JSONArray(AtomicFile(queue).readFully().toString(Charsets.UTF_8))
            for(i in 0 until rows.length())retain(StudioDesign.read(rows.getJSONObject(i).getJSONObject("design")))
        }
        StudioArtworkCleanup.remove(assets,used,System.currentTimeMillis())
    }}
    // Copy selected images into app-owned storage, so designs survive URI permission expiry.
    suspend fun importImage(uri:Uri,dimensions:CardDimensions?=null):String=withContext(Dispatchers.IO) {
        val id=UUID.randomUUID().toString()
        val file=AtomicFile(File(assets,id+".png"))
        // Preserve encoded source bytes, including EXIF orientation and full resolution.
        // The extension is retained for compatibility; ImageDecoder detects the actual format.
        val staging=File.createTempFile("import-", ".image",assets)
        try {
            staging.outputStream().use { stream ->
            app.contentResolver.openInputStream(uri)?.use { input ->
                val buffer=ByteArray(65536)
                var total=0L
                while(true){
                    val n=input.read(buffer)
                    if(n<0)break
                    total+=n
                    require(total<=50L*1024*1024){"Image exceeds 50 MiB"}
                    stream.write(buffer,0,n)
                }
            } ?: throw IOException("Cannot open image")
            }
            val probe=decodeLocal(staging,512){w,h->
                require(dimensions==null || CanvaGeometry.matches(dimensions,w,h)){"Image proportions do not match the card"}
            }
            probe.recycle()
            check(staging.renameTo(file.baseFile)){"Cannot save imported image"}
            "local:"+id
        } finally {staging.delete()}
    }
    suspend fun importCanvaPng(bytes:ByteArray):String=withContext(Dispatchers.IO){
        require(bytes.size<=25*1024*1024){"Artwork exceeds 25 MiB"}
        val id=UUID.randomUUID().toString()
        val staging=File.createTempFile("canva-", ".png",assets)
        try{
            staging.writeBytes(bytes)
            val probe=decodeLocal(staging,512)
            probe.recycle()
            check(staging.renameTo(File(assets,id+".png"))){"Cannot save Canva artwork"}
            "local:"+id
        }finally{staging.delete()}
    }
    private fun decodeLocal(file:File,maxEdge:Int,validate:(Int,Int)->Unit={_,_->}):Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)){decoder,info,_->
            val w=info.size.width
            val h=info.size.height
            require(w>0 && h>0){"Unsupported image"}
            validate(w,h)
            val scale=minOf(1.0,maxEdge.toDouble()/maxOf(w,h))
            decoder.setTargetSize((w*scale).toInt().coerceAtLeast(1),(h*scale).toInt().coerceAtLeast(1))
            decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
        }
    private fun artworkFile(ref:String):File {
        val key=java.security.MessageDigest.getInstance("SHA-256").digest(ref.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
        return File(assets,"artwork-"+key+".png")
    }
    suspend fun loadArtwork(ref:String,maxEdge:Int=1600):Bitmap?=withContext(Dispatchers.IO) {
        val file=artworkFile(ref)
        if(file.exists())decodeLocal(file,maxEdge) else null
    }
    suspend fun saveArtwork(ref:String,bitmap:Bitmap)=diskLock.withLock { withContext(Dispatchers.IO) {
        val file=AtomicFile(artworkFile(ref))
        val stream=file.startWrite()
        try {check(bitmap.compress(Bitmap.CompressFormat.PNG,100,stream));file.finishWrite(stream)}
        catch(e:Exception){file.failWrite(stream);throw e}
    }
    }
    suspend fun loadLocal(ref:String,maxEdge:Int=2400):Bitmap?=withContext(Dispatchers.IO) {
        if(!ref.startsWith("local:")) return@withContext null
        val file=File(assets,safeId(ref.removePrefix("local:"))+".png")
        if(file.exists())decodeLocal(file,maxEdge) else null
    }
}
