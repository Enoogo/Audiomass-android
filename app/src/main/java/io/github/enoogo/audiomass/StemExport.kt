package io.github.enoogo.audiomass

import android.net.Uri
import android.provider.DocumentsContract
import audio.*
import java.io.File
import kotlinx.coroutines.*

internal fun Session.exportStems(folder: Uri, format: Format) = task(tr("导出分轨")) {
    require(project.tracks.isNotEmpty()) { tr("请先添加音轨") }
    require(format==Format.WAV || format==Format.FLAC) { tr("分轨只支持 WAV 和 FLAC") }
    val p=project
    val root=DocumentsContract.buildDocumentUriUsingTree(folder,DocumentsContract.getTreeDocumentId(folder))
    val used=HashSet<String>()
    withContext(Dispatchers.IO) {
        for((index,track) in p.tracks.withIndex()) {
            ensureActive()
            val base=track.name.trim().replace(Regex("[\\\\/:*?\"<>|]"),"_").ifBlank {
                bilingual("音轨 ${index+1}","Track ${index+1}")
            }.take(70)
            var name=base+"."+format.extension
            var suffix=2
            while(!used.add(name.lowercase())) name="$base-$suffix.${format.extension}".also {suffix++}
            val uri=DocumentsContract.createDocument(app.contentResolver,root,format.mime,name)
                ?: error(tr("无法创建分轨文件"))
            val temp=File.createTempFile("stem-",".${format.extension}",app.cacheDir)
            try {
                val one=Project(listOf(track),master=p.master)
                Mixer(one,DiskReader(dir)).use { mixer ->
                    encode(temp,Spec(format,2,16),mixer,Span(0,p.duration)){ ensureActive() }
                }
                app.contentResolver.openOutputStream(uri,"wt")?.use { out ->
                    temp.inputStream().use { input -> input.copyTo(out) }
                } ?: error(tr("无法写入分轨文件"))
            } catch(e:Throwable) {
                runCatching { app.contentResolver.delete(uri,null,null) }
                throw e
            } finally { temp.delete() }
        }
    }
    status=bilingual("已导出 ${p.tracks.size} 条分轨","Exported ${p.tracks.size} stems")
}
