package io.github.enoogo.audiomass

import audio.tr
import audio.bilingual

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import audio.*
import java.io.*
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.*

private fun Session.fetch(link:String) = task(tr("下载并导入")) {
    val url=URL(link)
    require(url.protocol=="https" && url.host.isNotBlank() && url.userInfo==null) {tr("请输入 HTTPS 音频直链")}
    val tmp=File.createTempFile("web-",".tmp",app.cacheDir)
    try {
        withContext(Dispatchers.IO) {
            val connection=url.openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout=15000
                connection.readTimeout=25000
                connection.instanceFollowRedirects=false
                require(connection.responseCode in 200..299) { bilingual("HTTP ${connection.responseCode}，请提供可直接下载的网址","HTTP ${connection.responseCode}. Use a direct download link.") }
                connection.inputStream.use { input ->
                    tmp.outputStream().use { out ->
                        val bytes=ByteArray(65536)
                        while(true) {
                            ensureActive()
                            val n=input.read(bytes)
                            if(n<0)break
                            check(tmp.usableSpace>33554432) { tr("存储空间不足") }
                            out.write(bytes,0,n)
                        }
                    }
                }
            } finally {connection.disconnect()}
        }
        val source=engine.decode(Uri.fromFile(tmp))
        val name=Uri.decode(url.path.substringAfterLast('/')).ifBlank {url.host}
        commit(project.copy(tracks=project.tracks+Track(name,listOf(Clip(id(),source)))))
        select(project.tracks.lastIndex);cursor=0;range=null
        status=bilingual("已导入 $name","Imported $name")
    } finally { tmp.delete() }
}

data class TagEdit(val uri:Uri,val tags:Tags,val editable:Boolean,val warning:String)
private fun Session.inspect(uri:Uri) = task(tr("读取音频信息")) {
    tagEdit=withContext(Dispatchers.IO) {
        val resolver=app.contentResolver
        val reader=MediaMetadataRetriever()
        try {
            reader.setDataSource(app,uri)
            val mime=reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
            val mp3=mime=="audio/mpeg" || resolver.getType(uri)=="audio/mpeg"
            val data=if(mp3)runCatching { resolver.openInputStream(uri)!!.use { readTags(it) } }.getOrNull() else null
            if(data!=null)TagEdit(uri,data,true,"") else {
                val map=listOf("TIT2" to MediaMetadataRetriever.METADATA_KEY_TITLE,
                    "TPE1" to MediaMetadataRetriever.METADATA_KEY_ARTIST,"TALB" to MediaMetadataRetriever.METADATA_KEY_ALBUM,
                    "TCON" to MediaMetadataRetriever.METADATA_KEY_GENRE,"TYER" to MediaMetadataRetriever.METADATA_KEY_YEAR,
                    "TRCK" to MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
                TagEdit(uri,Tags(3,0,map.associate { it.first to reader.extractMetadata(it.second).orEmpty() },
                    reader.embeddedPicture?.takeIf { it.size<=MAX_TAG },emptyList()),false,
                    if(mp3)tr("该 ID3 扩展格式只支持查看") else tr("非 MP3 文件仅可查看"))
            }
        } finally { reader.release() }
    }
}

@Composable
fun HomeExtras(s:Session) {
    val close={s.commandSheet=""}
    if(s.commandSheet=="网址") {
        var link by remember {mutableStateOf("")}
        ToolSheet(tr("从网址导入"),close) {
            Text(tr("输入可直接下载的 HTTPS 音频地址，完成后加入新轨。"))
            OutlinedTextField(link,{link=it.trim()},label={Text(tr("音频网址"))},modifier=Modifier.fillMaxWidth())
            Button({close();s.fetch(link)},enabled=link.isNotBlank()) {Text(tr("下载并导入"))}
        }
    }
    if(s.commandSheet!="标签")return
    val open=rememberLauncherForActivityResult(OpenDocument()) { uri -> if(uri!=null)s.inspect(uri) }
    val item=s.tagEdit
    val cover=rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if(uri!=null && item!=null) s.task(tr("读取封面")) {
            val img=withContext(Dispatchers.IO) {
                s.app.contentResolver.openInputStream(uri)!!.use { input ->
                    val block=ByteArray(8192)
                    val data=ByteArrayOutputStream()
                    while(true) {
                        val n=input.read(block)
                        if(n<0)break
                        require(data.size()+n<=6*1024*1024) {tr("封面请小于 6 MiB")}
                        data.write(block,0,n)
                    }
                    data.toByteArray()
                }
            }
            require(img.size>8 && (img[0]==0x89.toByte() || img[0]==0xff.toByte())) { tr("请选择 JPEG 或 PNG") }
            s.tagEdit=item.copy(tags=item.tags.copy(picture=img))
        }
    }
    val save=rememberLauncherForActivityResult(CreateDocument("audio/mpeg")) { uri ->
        if(uri!=null && item!=null && item.editable) s.task(tr("保存 MP3 副本")) {
            require(uri!=item.uri)
            withContext(Dispatchers.IO) {
                val job=coroutineContext.job
                s.app.contentResolver.openInputStream(item.uri)!!.use { input ->
                    s.app.contentResolver.openOutputStream(uri,"wt")!!.use { out ->
                        writeTags(input,out,item.tags) {job.ensureActive()}
                    }
                }
            }
            s.status=tr("标签副本已保存")
        }
    }
    ToolSheet(tr("ID3 标签与封面"),close) {
        Row {
            FilledTonalButton({open.launch(arrayOf("audio/*","application/octet-stream"))}) {Text(tr("选取文件"))}
            if(item?.editable==true) TextButton({save.launch("AudioMass-tagged.mp3")}) {Text(tr("另存为 MP3"))}
        }
        if(item==null)Text(tr("选择 MP3 修改标签并另存副本，其他音频格式只读。"))
        else {
            if(!item.editable)Text(item.warning)
            val tags=item.tags
            val img=tags.picture
            if(img!=null) {
                val bitmap=remember(img) {
                    val opts=BitmapFactory.Options().apply {inJustDecodeBounds=true}
                    BitmapFactory.decodeByteArray(img,0,img.size,opts)
                    opts.inSampleSize=maxOf(1,maxOf(opts.outWidth,opts.outHeight)/384)
                    opts.inJustDecodeBounds=false
                    BitmapFactory.decodeByteArray(img,0,img.size,opts)?.asImageBitmap()
                }
                if(bitmap!=null) Image(bitmap,tr("专辑封面"),Modifier.size(124.dp))
            }
            if(item.editable) Tools {
                TextButton({cover.launch(arrayOf("image/jpeg","image/png"))}){Text(tr("选择封面"))}
                if(img!=null)TextButton({s.tagEdit=item.copy(tags=tags.copy(picture=null))}){Text(tr("清除封面"))}
            }
            for((id,label) in tagNames) OutlinedTextField(tags.fields[id].orEmpty(),
                {s.tagEdit=item.copy(tags=tags.copy(fields=tags.fields+(id to it.take(512))))},
                readOnly=!item.editable,label={Text(tr(label))},modifier=Modifier.fillMaxWidth(),singleLine=true)
        }
    }
}
