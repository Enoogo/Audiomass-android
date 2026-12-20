package io.github.enoogo.audiomass

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import audio.*

@Composable
internal fun Symbol(id:Int, label:String?=null, modifier:Modifier=Modifier, tint:Color=LocalContentColor.current) {
    Icon(painterResource(id),contentDescription=label,modifier=modifier.size(24.dp),tint=tint)
}

@Composable
internal fun EditorDock(s:Session, compact:Boolean, run:(Tool)->Unit) {
    val ids = s.toolLayout[1]
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val width = (maxWidth/ids.size.coerceAtLeast(1)).coerceIn(56.dp,112.dp)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                for(id in ids) key(id) {
                    val tool = tools.getValue(id)
                    DockButton(tool.title,tool.icon,compact,Modifier.width(width)) { run(tool) }
                }
            }
            if (ids.isEmpty()) Text(bilingual("在工具中添加快捷方式","Pin shortcuts in Tools"),style=MaterialTheme.typography.bodySmall)
        }
        DockButton(tr("工具"),R.drawable.ms_more_horiz,compact,
            Modifier.width(60.dp).background(cs.secondaryContainer,MaterialTheme.shapes.large)) { s.commandSheet="工具" }
    }
}

@Composable
private fun DockButton(label:String, icon:Int, compact:Boolean, modifier:Modifier, click:()->Unit) {
    Column(modifier.clip(MaterialTheme.shapes.large).clickable(onClick=click)
        .clearAndSetSemantics { contentDescription=label; role=Role.Button; onClick { click();true } }
        .height(if(compact)48.dp else 60.dp).padding(horizontal=2.dp),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
        Symbol(icon,tint=MaterialTheme.colorScheme.onSurfaceVariant)
        if (!compact) Text(label,style=MaterialTheme.typography.labelMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToolDrawer(s:Session, run:(Tool)->Unit) {
    var level by rememberSaveable { mutableIntStateOf(2) }
    var edit by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    var reset by remember { mutableStateOf(false) }
    val layout = s.toolLayout
    val cs = MaterialTheme.colorScheme
    fun close() { s.commandSheet="" }
    fun back() {
        when {
            search.isNotEmpty() -> search=""
            edit -> edit=false
            level==3 -> level=2
            else -> close()
        }
    }
    ModalBottomSheet(onDismissRequest=::close,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.94f).padding(horizontal=16.dp).imePadding()) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(tr(if (edit) "自定义工具" else if(level==2) "工具" else "更多工具"),Modifier.weight(1f),
                    style=MaterialTheme.typography.titleLarge)
                if (edit) IconButton({reset=true}) {
                    Symbol(R.drawable.ms_refresh,bilingual("恢复默认","Reset layout"))
                }
                TextButton({if(edit) { edit=false; search="" } else if(level==2) close() else back()}) {
                    Text(tr(if(edit || level==2)"完成" else "返回"))
                }
            }
            OutlinedTextField(search,{search=it.take(60)},Modifier.fillMaxWidth(),singleLine=true,
                leadingIcon={ Symbol(R.drawable.ms_search) },
                trailingIcon={ if(search.isNotEmpty()) IconButton({search=""}) { Symbol(R.drawable.ms_close,tr("取消")) } },
                placeholder={ Text(bilingual("搜索全部工具和效果","Search tools and effects")) },
                shape=CircleShape)
            if (edit) {
                Text(bilingual("选 1 放工具栏，2 放工具页，3 放更多工具。用箭头调整顺序。",
                    "1 = toolbar, 2 = Tools, 3 = More tools. Use arrows to reorder."),
                    Modifier.padding(vertical=10.dp),style=MaterialTheme.typography.bodySmall,color=cs.onSurfaceVariant)
            } else if(level==2 && search.isEmpty()) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    TextButton({edit=true}) {
                        Symbol(R.drawable.ms_tune)
                        Spacer(Modifier.width(6.dp))
                        Text(tr("自定义工具"))
                    }
                    TextButton({level=3}) {
                        Text(tr("更多工具"))
                        Symbol(R.drawable.ms_chevron_right)
                    }
                }
            }
            val query=search.trim()
            val ids=if(edit || query.isNotEmpty()) (1..3).flatMap { layout[it] }
                .filter { tools.getValue(it).title.contains(query,true) } else layout[level]
            AnimatedContent(targetState=edit to level,modifier=Modifier.weight(1f),label="Tool list",
                transitionSpec={ fadeIn(tween(180,60)) togetherWith fadeOut(tween(90)) }) { (editing,page) ->
                val state=rememberLazyListState()
                LaunchedEffect(query) { state.scrollToItem(0) }
                LazyColumn(Modifier.fillMaxSize(),state=state,contentPadding=PaddingValues(vertical=10.dp),
                    verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    if (ids.isEmpty()) item {
                        Text(bilingual("这里还没有工具","No matching tools"),Modifier.padding(18.dp))
                    }
                    if (editing) items(ids,key={it}) { id ->
                        val row=layout.level(id)
                        val position=layout[row].indexOf(id)
                        val t=tools.getValue(id)
                        Surface(Modifier.animateItem(),color=cs.surfaceContainerHigh,shape=MaterialTheme.shapes.medium) {
                            Column(Modifier.padding(horizontal=12.dp,vertical=6.dp)) {
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    Symbol(t.icon,tint=cs.primary)
                                    Text(t.title,Modifier.weight(1f).padding(horizontal=8.dp),style=MaterialTheme.typography.titleSmall)
                                    IconButton({s.configure(layout.place(id,row,position-1))},enabled=position>0) {
                                        Symbol(R.drawable.ms_arrow_upward,tr("上移")+t.title)
                                    }
                                    IconButton({s.configure(layout.place(id,row,position+1))},enabled=position<layout[row].lastIndex) {
                                        Symbol(R.drawable.ms_arrow_downward,tr("下移")+t.title)
                                    }
                                }
                                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                    val levels=listOf(bilingual("1 工具栏","1 Bar"),bilingual("2 工具","2 Tools"),bilingual("3 更多","3 More"))
                                    levels.forEachIndexed { i,name ->
                                        SegmentedButton(selected=row==i+1,onClick={if(row!=i+1) s.configure(layout.place(id,i+1))},
                                            shape=SegmentedButtonDefaults.itemShape(i,3),icon={}) {
                                            Text(name,style=MaterialTheme.typography.labelMedium,maxLines=1)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        val columns=if(Copy.english) 2 else 3
                        items(ids.chunked(columns)) { entries ->
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                for(id in entries) {
                                    val t=tools.getValue(id)
                                    Surface({close();run(t)},Modifier.weight(1f),shape=MaterialTheme.shapes.medium,
                                        color=if(page==2)cs.secondaryContainer else cs.surfaceContainerHigh) {
                                        Column(Modifier.heightIn(min=72.dp).padding(6.dp),
                                            horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                                            Symbol(t.icon)
                                            Text(t.title,style=MaterialTheme.typography.labelLarge)
                                        }
                                    }
                                }
                                repeat(columns-entries.size){Spacer(Modifier.weight(1f))}
                            }
                        }
                    }
                }
            }
        }
    }
    if(reset) AlertDialog(onDismissRequest={reset=false},title={Text(bilingual("恢复默认工具布局？","Restore the default layout?"))},
        confirmButton={TextButton({s.configure(ToolLayout.restore(defaultTools,null));reset=false}){Text(tr("确定"))}},
        dismissButton={TextButton({reset=false}){Text(tr("取消"))}})
}
