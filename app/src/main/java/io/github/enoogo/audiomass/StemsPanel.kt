package io.github.enoogo.audiomass

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import audio.*

@Composable
internal fun StemsPanel(s:Session,close:()->Unit) {
    var format by remember { mutableStateOf(Format.WAV) }
    val picker=rememberLauncherForActivityResult(OpenDocumentTree()) { uri ->
        if(uri!=null) { close();s.exportStems(uri,format) }
    }
    ToolSheet("分轨导出",close) {
        Text(bilingual("每条音轨生成一个保持时间位置的文件。选择文件夹后开始渲染。","Render one time-aligned file per track into a selected folder."))
        Tools {
            FilterChip(format==Format.WAV,{format=Format.WAV},{Text("WAV")})
            FilterChip(format==Format.FLAC,{format=Format.FLAC},{Text("FLAC")})
        }
        Text(bilingual("静音轨仍会生成静音文件，独奏状态不会影响分轨内容。每个文件从工程零点开始，便于在其他软件中对齐。","Muted tracks still create silent files. Solo state is ignored. Every file starts at project zero for alignment."),style=MaterialTheme.typography.bodySmall)
        Button({picker.launch(null)},enabled=s.project.tracks.isNotEmpty()) {Text(tr("选择输出文件夹"))}
    }
}
