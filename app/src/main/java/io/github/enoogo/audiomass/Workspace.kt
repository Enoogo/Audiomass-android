package io.github.enoogo.audiomass

import audio.tr
import audio.bilingual

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import audio.*
import kotlin.math.*

@Composable
fun ImportButton(s: Session, append: Boolean=false, done: ()->Unit) {
    val picker = rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris ->
        when {
            uris.size>1 -> s.importShared(uris,append)
            uris.size==1 -> s.openAudio(uris.first(),append,done)
        }
    }
    Button(onClick={ picker.launch(arrayOf("*/*")) }, enabled=s.busy.isEmpty()) {
        Symbol(if (append) R.drawable.ms_playlist_add else R.drawable.ms_audio_file)
        Spacer(Modifier.width(6.dp))
        Text(if(append) tr("追加到轨尾") else if (s.project.tracks.isEmpty()) tr("打开音频") else tr("导入新轨"))
    }
}

@Composable
fun Home(s: Session, go: (String)->Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        var help by remember { mutableStateOf(false) }
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text(tr("工作台"),Modifier.weight(1f),style=MaterialTheme.typography.headlineMedium)
            TextButton({help=true}) {
                Symbol(R.drawable.ms_help)
                Spacer(Modifier.width(6.dp))
                Text(bilingual("使用指南","Quick guide"))
            }
        }
        if(help) ToolSheet(tr("欢迎使用 AudioMass"),{help=false}) {
            Text(tr("打开音频，或加载双轨示例。编辑只影响应用中的工作副本。"))
            Text(tr("轻触定位，拖动建立选区。双击波形选中片段，按住端点调整范围。平移模式下双指缩放，移动模式下可跨轨拖放。"))
            Text(tr("剪辑面板可以改名、分割、复制和粘贴。让同轨两个片段部分重叠后点交叉淡化，再点一次可取消。"))
            Text(bilingual("在混音器调整每轨高度和声像。指定待录轨后，从当前指针处录音。点工具可分析节拍和频谱。",
                "Use Mix for track heights and panning. Arm one track to record at the playhead. Open Tools for tempo and spectrum analysis."))
            Text(bilingual("工具页可搜索所有命令。点自定义工具，选择一级工具栏、二级工具或三级更多，再用箭头排序。",
                "Search commands in Tools. Choose Customize tools to place and order shortcuts on the bar, in Tools or in More tools."))
            Text(tr("键盘可用空格播放，Ctrl 加 Z、Y、A、X、C、V 撤销、重做、全选、剪切、复制和粘贴。"))
            Text(tr("请主动保存草稿。卸载或清理应用前先导出 AMSS 工程。"))
        }
        Card(colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.secondaryContainer),
            shape=MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text(if(s.project.tracks.isEmpty()) tr("开始剪辑") else tr("当前工程"),style=MaterialTheme.typography.titleLarge)
                Text(if(s.project.tracks.isEmpty()) tr("选择本地音频或视频的声音轨道") else
                    bilingual("${s.project.tracks.size} 条轨道   ·   ${time(s.project.duration)}","Tracks: ${s.project.tracks.size}   ·   ${time(s.project.duration)}"),
                    style=MaterialTheme.typography.bodyMedium)
                Tools {
                    ImportButton(s) { go(if(s.project.tracks.size>1) "多轨" else "编辑") }
                    OutlinedButton({s.commandSheet="录音"}) {
                        Symbol(R.drawable.ms_mic)
                        Spacer(Modifier.width(6.dp))
                        Text(tr("录音"))
                    }
                }
                if(s.track!=null) Tools {
                    TextButton({ go(if(s.project.tracks.size>1)"多轨" else "编辑") }) {
                        Symbol(R.drawable.ms_graphic_eq)
                        Spacer(Modifier.width(6.dp))
                        Text(tr("继续编辑"))
                    }
                    if(s.project.duration>0) TextButton({s.commandSheet="导出"}) {
                        Symbol(R.drawable.ms_ios_share)
                        Spacer(Modifier.width(6.dp))
                        Text(tr("导出"))
                    }
                }
            }
        }
        MediaTools(s,true)
        s.sharedFile?.let { uri ->
            val context=androidx.compose.ui.platform.LocalContext.current
            OutlinedButton({s.guard {
                val intent=android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type=s.shareMime
                    putExtra(android.content.Intent.EXTRA_STREAM,uri)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(android.content.Intent.createChooser(intent,tr("分享导出文件")))
            }},Modifier.fillMaxWidth()) { Text(tr("分享刚导出的文件")) }
        }
        Drafts(s)
        if(s.project.tracks.isNotEmpty()) {
            Text(tr("音轨"),style=MaterialTheme.typography.titleMedium)
            TrackList(s)
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
fun TrackList(s: Session) {
    s.project.tracks.forEachIndexed { i,t ->
        val color=if (s.index==i) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant
        Card(onClick={ s.select(i) },colors=CardDefaults.cardColors(containerColor=color)) {
            Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("${i+1}  "+t.name,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                TextButton({ s.select(i); s.update(t.copy(mute=!t.mute)) }) { Text(if(t.mute)tr("已静音") else tr("静音")) }
                TextButton({ s.select(i); s.update(t.copy(solo=!t.solo)) }) { Text(if(t.solo)tr("已独奏") else tr("独奏")) }
            }
        }
    }
}

@Composable
fun Editor(s: Session, multi: Boolean) = PhoneEditor(s,multi)

@Composable
fun Drafts(s: Session) {
    var label by remember { mutableStateOf(tr("我的工程")) }
    var fresh by remember { mutableStateOf(false) }
    var choose by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val drafts=remember(s.draftRevision,refresh) { s.drafts.listFiles()?.filter { it.extension=="json" }?.sortedByDescending { it.lastModified() }.orEmpty() }
    if(s.track!=null) {
        OutlinedTextField(label,{label=it},label={Text(tr("草稿名称"))},singleLine=true)
        Tools {
            FilledTonalButton({choose=true}) {Text(tr("保存草稿"))}
            TextButton({fresh=true}) { Text(tr("新建工程")) }
        }
        if(choose) SaveDraftDialog(s,label){choose=false}
    }
    if(drafts.isNotEmpty()) Text(tr("本地草稿 · 卸载前请导出工程"),style=MaterialTheme.typography.titleMedium)
    var page by remember(drafts) {mutableIntStateOf(0)}
    if(drafts.size>10) Tools {
        IconButton({page--},enabled=page>0){Symbol(R.drawable.ms_skip_previous,bilingual("上一页","Previous"))}
        Text("${page+1} / ${(drafts.size+9)/10}")
        IconButton({page++},enabled=(page+1)*10<drafts.size){Symbol(R.drawable.ms_skip_next,bilingual("下一页","Next"))}
    }
    drafts.drop(page*10).take(10).forEach { file ->
        Row(verticalAlignment=Alignment.CenterVertically) {
            TextButton({s.restoreDraft(file)},Modifier.weight(1f)) {
                Text(file.nameWithoutExtension.substringBeforeLast("-")+" · "+java.text.DateFormat.getDateTimeInstance(3,3).format(java.util.Date(file.lastModified())))
            }
            var deleting by remember(file) { mutableStateOf(false) }
            TextButton({deleting=true}) {Text(tr("删除"))}
            if(deleting) AlertDialog(onDismissRequest={deleting=false},title={Text(tr("删除这个本地草稿？"))},
                confirmButton={TextButton({file.delete(); deleting=false; refresh++}) {Text(tr("删除"))}},
                dismissButton={TextButton({deleting=false}){Text(tr("取消"))}})
        }
    }
    StoragePanel(s)
    if(fresh) AlertDialog(onDismissRequest={fresh=false},title={Text(tr("新建空工程？"))},text={Text(tr("未保存的编辑将丢失。"))},
        confirmButton={TextButton({s.reset();fresh=false}) {Text(tr("新建"))}},
        dismissButton={TextButton({fresh=false}) {Text(tr("取消"))}})
}
