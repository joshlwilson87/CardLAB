package com.cardlab.android

import java.io.File
import java.io.IOException

internal object StudioArtworkCleanup {
    private val pattern=Regex("(?i)([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|artwork-[0-9a-f]{64})\\.png")
    fun remove(directory:File,used:Set<String>,now:Long):Int {
        val cutoff=now-7L*24*60*60*1000
        return (directory.listFiles() ?: throw IOException("Cannot inspect artwork")).count{
            it.isFile && pattern.matches(it.name) && it.name !in used &&
                it.lastModified()>0 && it.lastModified()<cutoff && it.delete()
        }
    }
}
