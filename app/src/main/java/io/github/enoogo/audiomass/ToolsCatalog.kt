package io.github.enoogo.audiomass

import audio.*
import io.github.enoogo.audiomass.R.drawable as IconId

internal data class Tool(
    val id: String, val name: String, val icon: Int, val defaultLevel: Int = 3,
    val fx: Effect? = null
) {
    val title: String get() = fx?.title ?: tr(name)
}

/** Keys survive locale changes, label edits and effect reordering. */
internal val tools = buildList {
    add(Tool("edit","剪辑",IconId.ms_content_cut,1))
    add(Tool("effects","效果",IconId.ms_auto_fix_high,1))
    add(Tool("mix","混音",IconId.ms_instant_mix,1))
    add(Tool("export","导出",IconId.ms_ios_share,1))

    add(Tool("split","分割",IconId.ms_call_split,2))
    add(Tool("cut","剪切",IconId.ms_content_cut,2))
    add(Tool("copy","复制",IconId.ms_content_copy,2))
    add(Tool("paste","粘贴",IconId.ms_content_paste,2))
    add(Tool("delete","删除",IconId.ms_delete,2))
    add(Tool("time","精确选区",IconId.ms_schedule,2))
    add(Tool("properties","片段属性",IconId.ms_tune,2))
    add(Tool("measure","电平频谱",IconId.ms_equalizer,2))
    add(Tool("live","实时频谱",IconId.ms_stacked_line_chart,2))
    add(Tool("tempo","节拍",IconId.ms_timer,2))
    add(Tool("markers","标记",IconId.ms_flag,2))
    add(Tool("fit","全览",IconId.ms_center_focus_strong,2))
    add(Tool("center","居中",IconId.ms_vertical_align_center,2))
    add(Tool("view","视图设置",IconId.ms_view_compact,2))
    add(Tool("draft","保存草稿",IconId.ms_save,2))

    add(Tool("channels","声道与峰值",IconId.ms_graphic_eq,2))
    add(Tool("previous","上一位置",IconId.ms_skip_previous,2))
    add(Tool("next","下一位置",IconId.ms_skip_next,2))
    add(Tool("import","导入新轨",IconId.ms_audio_file))
    add(Tool("append","追加到轨尾",IconId.ms_playlist_add))
    add(Tool("open","打开工程",IconId.ms_folder_open))
    add(Tool("convert","格式转换",IconId.ms_transform))
    add(Tool("raw","导入裸 PCM",IconId.ms_settings_input_component))
    add(Tool("url","从网址导入",IconId.ms_link))
    add(Tool("tags","ID3 标签",IconId.ms_sell))
    add(Tool("record","录音",IconId.ms_mic))
    add(Tool("lane","空白轨",IconId.ms_add))
    add(Tool("crop","保留选区",IconId.ms_crop))
    add(Tool("silence","插入静音",IconId.ms_space_bar))
    add(Tool("duplicate","复制片段",IconId.ms_content_copy))
    add(Tool("move","移到指针",IconId.ms_move_up))
    add(Tool("crossfade","交叉淡化",IconId.ms_merge))
    add(Tool("zero","过零点",IconId.ms_graphic_eq))
    add(Tool("sample","采样点",IconId.ms_straighten))
    add(Tool("selectClip","全选片段",IconId.ms_select_all))
    add(Tool("selectSong","全选工程",IconId.ms_select_all))
    add(Tool("clear","取消选区",IconId.ms_deselect))
    add(Tool("visible","选择可见区域",IconId.ms_visibility))
    add(Tool("openClip","打开片段",IconId.ms_open_in_new))
    add(Tool("addMarker","加标记",IconId.ms_bookmark_add))
    add(Tool("end","跳到结尾",IconId.ms_skip_next))
    add(Tool("stats","性能统计",IconId.ms_speed))
    add(Tool("stems","分轨导出",IconId.ms_library_music))
    add(Tool("chain","效果链",IconId.ms_auto_fix_high,2))
    Effect.entries.forEach { add(Tool("fx-"+it.name,"",IconId.ms_auto_fix_high,fx=it)) }
}.associateBy { it.id }

internal val defaultTools = (1..3).map { level ->
    tools.values.filter { it.defaultLevel==level }.map { it.id }
}

internal fun Session.runEditorTool(tool: Tool) = guard {
    commandSheet=""
    if (tool.fx!=null) {
        checkNotNull(clip) { tr("请先选择片段") }
        commandSheet=tool.id
        return@guard
    }
    when(tool.id) {
        "channels" -> inspectChannels(clip==null || range?.let {clip?.overlap(it)==null}==true)
        "next","previous" -> seekBoundary(tool.id=="next")
        "measure" -> {
            check(project.duration>0) { tr("请先打开音频") }
            measure()
        }
        "fit" -> transform(0f)
        "center" -> viewStart=(cursor-visible/2).coerceIn(0,maxOf(0L,project.duration-visible))
        "time" -> commandSheet="时间"
        "url" -> commandSheet="网址"
        "tags" -> commandSheet="标签"
        "raw" -> commandSheet="PCM"
        "lane" -> addLane()
        "end" -> { pause(); cursor=project.duration }
        "visible","selectSong" -> {
            check(project.duration>0) { tr("请先打开音频") }
            pause()
            val span=if(tool.id=="visible") Span(viewStart,viewStart+visible) else Span(0,project.duration)
            range=span
            cursor=span.start
        }
        "openClip" -> {
            val c=checkNotNull(clip) { tr("请先选择片段") }
            pause()
            cursor=c.start
            range=Span(c.start,c.end)
            zoom=(project.duration.toDouble()/c.length).toFloat().coerceIn(1f,8192f)
            viewStart=c.start.coerceAtMost(project.duration-visible)
            singleClip=true
            openEditor=true
        }
        "sample","properties" -> {
            checkNotNull(clip) { tr("请先选择片段") }
            pause()
            commandSheet=tool.name
        }
        "zero" -> snapZero()
        "selectClip" -> {
            val c=checkNotNull(clip) { tr("请先选择片段") }
            pause()
            range=Span(c.start,c.end)
            cursor=c.start
        }
        "clear" -> { pause(); range=null }
        "silence" -> commandSheet="静音时长"
        "effects" -> {
            checkNotNull(clip) { tr("请先选择片段") }
            commandSheet=tool.name
        }
        "export" -> {
            check(project.duration>0) { tr("请先打开音频") }
            commandSheet=tool.name
        }
        "cut","copy","paste","split","delete","duplicate","move","crop","crossfade","addMarker" -> command(tool.name)
        "edit","mix","markers","view","tempo","record","live","stats","draft","stems","chain" -> commandSheet=tool.name
        else -> error(bilingual("未知工具","Unknown tool")+": "+tool.id)
    }
}
