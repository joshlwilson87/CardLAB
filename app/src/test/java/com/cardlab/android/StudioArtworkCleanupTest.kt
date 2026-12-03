package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

class StudioArtworkCleanupTest {
    @Test fun onlyOldUnreferencedRecognizedArtworkIsRemoved(){
        val dir=Files.createTempDirectory("studio-cleanup").toFile()
        val now=System.currentTimeMillis()
        val week=7L*24*60*60*1000
        fun asset(name:String,age:Long)=File(dir,name).apply{
            writeText("test")
            check(setLastModified(now-age))
        }
        try{
            val unused=asset(UUID.randomUUID().toString()+".png",week+60000)
            val used=asset(UUID.randomUUID().toString()+".png",week+60000)
            val cached=asset("artwork-"+"a".repeat(64)+".png",week+60000)
            val recent=asset(UUID.randomUUID().toString()+".png",60000)
            val unknown=asset("unknown.png",week+60000)
            val staging=asset("import-temp.image",week+60000)
            assertEquals(2,StudioArtworkCleanup.remove(dir,setOf(used.name),now))
            assertFalse(unused.exists());assertFalse(cached.exists())
            assertTrue(used.exists());assertTrue(recent.exists())
            assertTrue(unknown.exists());assertTrue(staging.exists())
        }finally{dir.deleteRecursively()}
    }
}
