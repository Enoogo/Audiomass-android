package io.github.enoogo.audiomass

import androidx.compose.material3.*
import androidx.compose.runtime.*
import audio.*
import java.io.File
import kotlinx.coroutines.*
import org.json.JSONObject

private val managedSource=Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\.(pcm|peaks)")

/** A second scan before deletion must agree with the preview. Fail closed if
 * any draft is unreadable. Only the application's UUID-named working files qualify. */
private suspend fun Session.unusedSources():Map<File,Long> {
    require(!recovery.failed) { bilingual("请先修复工作区，再进行清理","Restore the workspace before cleanup") }
    recovery.flush()
    val retained=projectsInMemory()
    val pending=listOfNotNull(clipboard?.source,take,pendingExport?.take)
    return withContext(Dispatchers.IO) {
        val live=pending.mapTo(HashSet()) { it.id }
        fun retain(p:Project) {
            for(t in p.tracks)for(c in t.clips) live.add(c.source.id)
        }
        retained.forEach(::retain)
        val saved=checkNotNull(drafts.listFiles()) { tr("无法完成操作") }
        for(f in saved) if (f.extension=="json") {
            ensureActive()
            check(f.length() in 1..MAX_SESSION_BYTES) { tr("保存失败") }
            retain(parseProject(JSONObject(f.readText())))
        }
        val root=dir.canonicalFile
        val candidates=mutableMapOf<File,Long>()
        for(f in checkNotNull(root.listFiles())) {
            ensureActive()
            if(f.nameWithoutExtension in live || !managedSource.matches(f.name)) continue
            if(f.isFile && f.canonicalFile==f) candidates[f]=f.length()
        }
        candidates
    }
}

@Composable
internal fun StoragePanel(s:Session) {
    var review by remember { mutableStateOf<Map<File,Long>?>(null) }
    TextButton({s.task(bilingual("核对工作文件","Checking working files")) {
        val files=s.unusedSources()
        if(files.isEmpty())s.status=bilingual("没有可清理的文件","Nothing to clean up")
        else review=files
    }}) {Text(bilingual("检查无引用的工作文件","Check unused working files"))}
    val files=review ?: return
    val size="%.2f MiB".format(files.values.sum()/1048576.0)
    AlertDialog(onDismissRequest={review=null},
        title={Text(bilingual("清理 $size？","Free $size?"))},
        text={Text(bilingual("将永久移除 ${files.size} 个未被当前工程、历史、草稿或剪贴板引用的应用工作文件。外部原文件不受影响。",
            "Permanently remove ${files.size} unused working files. The project, history, drafts, clipboard and external originals are protected."))},
        dismissButton={TextButton({review=null}){Text(tr("取消"))}},
        confirmButton={TextButton({
            review=null
            s.task(bilingual("清理工作文件","Removing unused files")) {
                val current=s.unusedSources()
                val removed=withContext(Dispatchers.IO) {
                    var bytes=0L
                    for((f,length) in files) {
                        ensureActive()
                        if(current[f]!=length || f.length()!=length || f.canonicalFile!=f) continue
                        check(f.delete()) { bilingual("无法删除工作文件","Cannot remove working file") }
                        bytes+=length
                    }
                    bytes
                }
                s.status=bilingual("已释放 ","Released ")+"%.2f MiB".format(removed/1048576.0)
            }
        }){Text(bilingual("永久清理","Remove permanently"))}})
}
