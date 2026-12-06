package com.audiobookdownloader

import java.io.File

internal object CoverDiskQuota {
    const val LIMIT=48L*1024*1024
    private const val STALE_TEMP_MS=24L*60*60*1000

    /** Decoding and network reads run concurrently. Only publication and eviction are serialized. */
    @Synchronized fun publish(temp:File,destination:File) {
        if(!temp.renameTo(destination))return
        val now=System.currentTimeMillis()
        val files=destination.parentFile?.listFiles()?.filter { file ->
            if(file.name.endsWith(".tmp")) {
                if(now-file.lastModified()>STALE_TEMP_MS)file.delete()
                false
            } else file.isFile
        } ?: return
        var bytes=files.sumOf{it.length()}
        if(bytes<=LIMIT)return
        for(old in files.filter{it!=destination}.sortedBy{it.lastModified()}) {
            val length=old.length()
            if(old.delete())bytes-=length
            if(bytes<=LIMIT)break
        }
    }
}
