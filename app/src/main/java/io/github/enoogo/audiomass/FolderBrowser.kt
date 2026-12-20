package io.github.enoogo.audiomass

import android.net.Uri
import android.provider.DocumentsContract as Docs
import android.provider.DocumentsContract.Document as Doc
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import audio.*
import java.io.File
import kotlinx.coroutines.*

private data class Entry(val id:String,val name:String,val folder:Boolean,val bytes:Long)

@Composable
fun FolderBrowser(s:Session) {
    val pick=rememberLauncherForActivityResult(OpenDocumentTree()) { uri ->
        if(uri!=null) {s.browserTree=uri;s.commandSheet="文件夹"}
    }
    OutlinedButton({
        if(s.browserTree==null)pick.launch(null) else s.commandSheet="文件夹"
    },Modifier.fillMaxWidth()) {
        Symbol(R.drawable.ms_folder_open)
        Spacer(Modifier.width(8.dp))
        Text(bilingual("浏览文件夹与试听","Browse & preview a folder"))
    }
    val tree=s.browserTree ?: return
    if(s.commandSheet!="文件夹")return
    val root=remember(tree){Entry(Docs.getTreeDocumentId(tree),bilingual("根目录","Root"),true,0)}
    var path by remember(tree){mutableStateOf(listOf(root))}
    var files by remember(tree,path){mutableStateOf<List<Entry>?>(null)}
    var error by remember(tree,path){mutableStateOf("")}
    var query by remember(tree,path){mutableStateOf("")}
    var selected by remember(tree,path,query){mutableStateOf<Entry?>(null)}
    var page by remember(tree,path,query){mutableIntStateOf(0)}
    LaunchedEffect(tree,path) {
        try {
            files=withContext(Dispatchers.IO) {
                val uri=Docs.buildChildDocumentsUriUsingTree(tree,path.last().id)
                val fields=arrayOf(Doc.COLUMN_DOCUMENT_ID,Doc.COLUMN_DISPLAY_NAME,Doc.COLUMN_MIME_TYPE,Doc.COLUMN_SIZE)
                s.app.contentResolver.query(uri,fields,null,null,null)?.use { rows ->
                    buildList {
                        while(rows.moveToNext()) {
                            ensureActive()
                            check(size<10000) { bilingual("目录超过 10000 项，请选择子目录", "More than 10,000 entries. Choose a subfolder.") }
                            add(Entry(rows.getString(0),rows.getString(1).orEmpty(),
                                rows.getString(2)==Doc.MIME_TYPE_DIR,rows.getLong(3)))
                        }
                    }.sortedWith(compareByDescending<Entry>{it.folder}.thenBy {it.name.lowercase()})
                } ?: error(tr("无法完成操作"))
            }
        } catch(e:Exception) {
            currentCoroutineContext().ensureActive()
            error=e.message ?: tr("无法完成操作")
        }
    }
    val matches=remember(files,query){files.orEmpty().filter {it.name.contains(query,true)}}
    ToolSheet(bilingual("文件浏览","Files"),{s.commandSheet=""}) {
        Tools {
            TextButton({path=path.dropLast(1)},enabled=path.size>1){
                Symbol(R.drawable.ms_arrow_upward)
                Text(path.last().name)
            }
            TextButton({pick.launch(tree)}){Text(bilingual("切换文件夹","Change folder"))}
        }
        OutlinedTextField(query,{query=it},singleLine=true,label={Text(bilingual("搜索当前目录","Search this folder"))})
        if(error.isNotBlank()) Text(error) else if(files==null) LinearProgressIndicator()
        else {
            Tools {
                Text("${matches.size}  ·  ${page+1} / ${maxOf(1,(matches.size+11)/12)}")
                IconButton({page--;selected=null},enabled=page>0){
                    Symbol(R.drawable.ms_skip_previous,bilingual("上一页","Previous page"))
                }
                IconButton({page++;selected=null},enabled=(page+1)*12<matches.size){
                    Symbol(R.drawable.ms_skip_next,bilingual("下一页","Next page"))
                }
            }
            matches.drop(page*12).take(12).forEach { item ->
                TextButton({
                    if(item.folder)path=path+item else selected=if(selected==item)null else item
                },Modifier.fillMaxWidth()) {
                    Symbol(if(item.folder) R.drawable.ms_folder else R.drawable.ms_audio_file)
                    Text(item.name,Modifier.weight(1f).padding(horizontal=6.dp))
                    if(!item.folder)Text("${item.bytes/1024} KiB",style=MaterialTheme.typography.labelSmall)
                }
                if(item==selected) {
                    val uri=Docs.buildDocumentUriUsingTree(tree,item.id)
                    Tools {
                        TextButton({s.previewFile(uri)}){Text(tr("试听"))}
                        TextButton({s.commandSheet="";s.openAudio(uri,false){s.openEditor=true}}){Text(tr("打开音频"))}
                        TextButton({s.conversion=uri;s.commandSheet="导出"}){Text(bilingual("转换","Convert"))}
                    }
                }
            }
        }
    }
}

private fun Session.previewFile(uri:Uri)=task(tr("试听")) {
    val source=engine.decode(uri)
    try {
        val p=Project(listOf(Track("",listOf(Clip(1,source)))))
        engine.play(p,Span(0,p.duration),false){}
    } finally {
        File(dir,source.id+".pcm").delete()
        File(dir,source.id+".peaks").delete()
    }
}
