package io.github.enoogo.audiomass

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import audio.*

enum class DraftKind { PROJECT, TRACK, SELECTION, CLIPBOARD }

@Composable
internal fun DraftForm(s:Session,name:String,onName:(String)->Unit,kind:DraftKind,choose:(DraftKind)->Unit) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        OutlinedTextField(name,onName,label={Text(tr("草稿名称"))},singleLine=true)
        Spacer(Modifier.height(12.dp))
        val options=listOf(
            bilingual("整个工程","Entire project") to s.project.duration,
            bilingual("当前轨道","Current track") to s.track?.clips?.maxOfOrNull { it.end },
            bilingual("选区混音","Selection mix") to s.range?.length,
            bilingual("剪贴板","Clipboard") to s.clipboard?.length)
        DraftKind.entries.forEachIndexed { i,type ->
            val (label,frames)=options[i]
            val enabled=frames!=null
            Row(Modifier.fillMaxWidth().heightIn(min=52.dp)
                .selectable(kind==type,enabled=enabled,role=Role.RadioButton){ choose(type) },
                verticalAlignment=Alignment.CenterVertically) {
                RadioButton(kind==type,null,enabled=enabled)
                Spacer(Modifier.width(8.dp))
                Text(label,Modifier.weight(1f),color=if(enabled)MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
                if(frames!=null)Text(time(frames),style=MaterialTheme.typography.labelSmall)
            }
        }
        Text(when(kind) {
            DraftKind.PROJECT -> bilingual("保留所有轨道、原始素材引用和标记。","Keep all tracks, source references and markers.")
            DraftKind.TRACK -> bilingual("保留原时间位置和推子设置，清除静音、独奏和待录。","Keep position and faders, clear mute, solo and arm.")
            DraftKind.SELECTION -> bilingual("把可听选区渲染为一条新轨，保留范围内的标记。","Render the audible range to a new track with its markers.")
            DraftKind.CLIPBOARD -> bilingual("单独保存已复制的片段。","Save only the copied audio.")
        },style=MaterialTheme.typography.bodySmall)
    }
}
