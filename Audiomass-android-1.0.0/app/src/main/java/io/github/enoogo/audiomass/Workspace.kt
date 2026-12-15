package io.github.enoogo.audiomass

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import audio.*
import kotlin.math.*

@Composable
fun ImportButton(s: Session, append: Boolean=false, done: ()->Unit) {
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri!=null) s.openAudio(uri,append,done)
    }
    Button(onClick={ picker.launch(arrayOf("audio/*","video/*")) }, enabled=s.busy.isEmpty()) {
        Text(if(append) "追加到轨尾" else if (s.project.tracks.isEmpty()) "打开音频" else "导入新轨")
    }
}

@Composable
fun Home(s: Session, go: (String)->Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        Text("工作台",style=MaterialTheme.typography.headlineMedium)
        Card(colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.secondaryContainer)) {
            Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(if(s.project.tracks.isEmpty()) "开始剪辑" else "当前工程",style=MaterialTheme.typography.titleLarge)
                Text(if(s.project.tracks.isEmpty()) "选择本地音频或视频的声音轨道" else
                    "${s.project.tracks.size} 条轨道   ·   ${time(s.project.duration)}")
                ImportButton(s) { go(if(s.project.tracks.size>1) "多轨" else "编辑") }
                if(s.track!=null) OutlinedButton({ go("编辑") }) { Text("继续编辑") }
            }
        }
        MediaTools(s,true)
        Drafts(s)
        Text("音轨",style=MaterialTheme.typography.titleMedium)
        TrackList(s)
    }
}

@Composable
fun TrackList(s: Session) {
    s.project.tracks.forEachIndexed { i,t ->
        val color=if (s.index==i) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant
        Card(onClick={ s.select(i) },colors=CardDefaults.cardColors(containerColor=color)) {
            Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("${i+1}  "+t.name,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                TextButton({ s.select(i); s.update(t.copy(mute=!t.mute)) }) { Text(if(t.mute)"已静音" else "静音") }
                TextButton({ s.select(i); s.update(t.copy(solo=!t.solo)) }) { Text(if(t.solo)"已独奏" else "独奏") }
            }
        }
    }
}

@Composable
fun Controls(s: Session) {
    val duration=s.project.duration
    if(duration>0) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            Text(time(s.cursor),fontFamily=FontFamily.Monospace,color=MaterialTheme.colorScheme.primary)
            Text(time(duration),fontFamily=FontFamily.Monospace)
        }
        Slider(s.cursor.toFloat()/duration, { s.pause(); s.cursor=(duration.toDouble()*it).roundToLong() })
        Row(Modifier.horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically) {
            TextButton({ s.pause(); s.cursor=s.range?.start ?: 0 }) { Text("回到起点") }
            Button(s::toggle, enabled=s.busy.isEmpty()) { Text(if(s.playing) "暂停" else "播放") }
            FilterChip(s.loop,{ s.pause(); s.loop=!s.loop },label={ Text("循环") },modifier=Modifier.padding(start=10.dp))
        }
    }
}

@Composable
fun Editor(s: Session, multi: Boolean) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(if(multi)"多轨混音" else "波形编辑",style=MaterialTheme.typography.titleLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                ImportButton(s) {}
                if(s.track!=null) ImportButton(s,true) {}
            }
            MediaTools(s,false)
            WaveEditor(s,multi)
        }
        Controls(s)
    }
}

@Composable
fun Drafts(s: Session) {
    var label by remember { mutableStateOf("我的工程") }
    var fresh by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val drafts=remember(s.draftRevision,refresh) { s.drafts.listFiles()?.filter { it.extension=="json" }?.sortedByDescending { it.lastModified() }.orEmpty() }
    if(s.track!=null) {
        OutlinedTextField(label,{label=it},label={Text("草稿名称")},singleLine=true)
        Tools {
            FilledTonalButton({s.saveDraft(label)}) {Text("保存草稿")}
            TextButton({fresh=true}) { Text("新建工程") }
        }
    }
    if(drafts.isNotEmpty()) Text("本地草稿 · 卸载前请导出工程",style=MaterialTheme.typography.titleMedium)
    drafts.forEach { file ->
        Row(verticalAlignment=Alignment.CenterVertically) {
            TextButton({s.restoreDraft(file)},Modifier.weight(1f)) {
                Text(file.nameWithoutExtension.substringBeforeLast("-")+" · "+java.text.DateFormat.getDateTimeInstance(3,3).format(java.util.Date(file.lastModified())))
            }
            var deleting by remember(file) { mutableStateOf(false) }
            TextButton({deleting=true}) {Text("删除")}
            if(deleting) AlertDialog(onDismissRequest={deleting=false},title={Text("删除这个本地草稿？")},
                confirmButton={TextButton({file.delete(); deleting=false; refresh++}) {Text("删除")}},
                dismissButton={TextButton({deleting=false}){Text("取消")}})
        }
    }
    if(fresh) AlertDialog(onDismissRequest={fresh=false},title={Text("新建空工程？")},text={Text("未保存的编辑将丢失。")},
        confirmButton={TextButton({s.reset();fresh=false}) {Text("新建")}},
        dismissButton={TextButton({fresh=false}) {Text("取消")}})
}
