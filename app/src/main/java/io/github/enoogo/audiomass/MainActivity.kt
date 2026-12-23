package io.github.enoogo.audiomass

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.activity.result.contract.ActivityResultContracts
import audio.tr
import audio.bilingual
import audio.Copy
import androidx.compose.ui.semantics.*

import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.*

class MainActivity : ComponentActivity() {
    private val session by lazy { androidx.lifecycle.ViewModelProvider(this)[Session::class.java] }
    override fun onStop() {
        if (!isChangingConfigurations) {
            session.pause()
            session.recording=false
            session.recovery.schedule(immediate=true)
        }
        super.onStop()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val dark=(resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK)==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(if(dark) 0xff101514.toInt() else 0xfff7faf9.toInt()))
        val locale=resources.configuration.locales[0].language
        Copy.english=when(getSharedPreferences("settings",0).getString("language","system")) {
            "zh" -> false
            "en" -> true
            else -> locale!="zh"
        }
        session.recovery.start()
        savedInstanceState?.getBundle("export")?.let { session.pendingExport=ExportRequest.from(it) }
        setContent {
            if(session.recovery.ready) Studio(session)
            else Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) { CircularProgressIndicator() }
        }
        if(savedInstanceState==null) session.recovery.afterLoad { receive(intent) }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        session.pendingExport?.let { outState.putBundle("export",it.bundle()) }
        super.onSaveInstanceState(outState)
    }
    private val destination=registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        session.recovery.afterLoad {
            val request=session.pendingExport
            session.pendingExport=null
            session.conversion=null
            session.take=null
            val uri=result.data?.data
            if(result.resultCode==RESULT_OK && uri!=null) {
                if(request!=null && (!session.recovery.failed || request.input!=null || request.take!=null)) {
                    session.export(uri,request.spec,request.input,request.take)
                } else session.status=bilingual("无法恢复导出参数，请重新导出","Export settings unavailable. Start export again.")
            }
        }
    }
    internal fun saveAs(intent: Intent, request: ExportRequest) {
        session.task(bilingual("保存编辑进度","Saving session")) {
            session.pause()
            session.recovery.flush()
            session.pendingExport=request
            try {
                destination.launch(intent)
            } catch(e: Exception) {
                session.pendingExport=null
                throw e
            }
        }
    }
    private val widgetPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            session.independent=true
            session.commandSheet=""
            session.record()
        } else session.status=tr("未获得麦克风权限，原工程未改变")
    }
    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent)
        session.recovery.afterLoad { receive(intent) }
    }
    @Suppress("DEPRECATION")
    private fun receive(input:Intent) {
        // A private alias prevents an external ACTION_VIEW/SEND from starting the microphone.
        if(input.component?.className=="$packageName.QuickRecord") {
            if(session.busy.isEmpty()) widgetPermission.launch(android.Manifest.permission.RECORD_AUDIO)
            return
        }
        val items=when(input.action) {
            Intent.ACTION_VIEW -> listOfNotNull(input.data)
            Intent.ACTION_SEND -> listOfNotNull(input.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> input.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            else -> emptyList()
        }.filter { it.scheme=="content" }.distinct().take(32)
        if(items.isNotEmpty())session.importShared(items)
    }
    override fun dispatchKeyEvent(event:KeyEvent):Boolean {
        if(session.activePage!="项目" && session.busy.isEmpty() && session.commandSheet.isEmpty() &&
            event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0) {
            when(event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val next=event.keyCode==KeyEvent.KEYCODE_DPAD_RIGHT
                    if(event.isShiftPressed) session.seekBoundary(next) else {
                        val step=if(event.isCtrlPressed) 1L else maxOf(1L,session.visible/200)
                        session.seek(session.cursor+if(next) step else -step)
                    }
                }
                KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if(session.activePage!="多轨") return super.dispatchKeyEvent(event)
                    session.select(session.index+if(event.keyCode==KeyEvent.KEYCODE_DPAD_DOWN)1 else -1)
                }
                KeyEvent.KEYCODE_R -> session.commandSheet="录音"
                KeyEvent.KEYCODE_M -> session.command("加标记")
                KeyEvent.KEYCODE_SPACE -> session.toggle()
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> session.toggle()
                KeyEvent.KEYCODE_MOVE_HOME -> session.seek(0)
                KeyEvent.KEYCODE_MOVE_END -> session.seek(session.project.duration)
                KeyEvent.KEYCODE_GRAVE -> { session.pause(); session.range=null }
                KeyEvent.KEYCODE_0 -> session.transform(0f)
                KeyEvent.KEYCODE_TAB -> session.runEditorTool(tools.getValue("center"))
                KeyEvent.KEYCODE_MEDIA_STOP -> { session.pause(); session.cursor=session.range?.start ?: 0L }
                KeyEvent.KEYCODE_DEL,KeyEvent.KEYCODE_FORWARD_DEL -> session.command("删除")
                KeyEvent.KEYCODE_EQUALS,KeyEvent.KEYCODE_PLUS -> session.transform(2f)
                KeyEvent.KEYCODE_MINUS -> session.transform(.5f)
                else -> if(event.isCtrlPressed || event.isShiftPressed) when(event.keyCode) {
                    KeyEvent.KEYCODE_Z -> if(event.isCtrlPressed && event.isShiftPressed)session.redo() else session.undo()
                    KeyEvent.KEYCODE_Y -> session.redo()
                    KeyEvent.KEYCODE_C -> session.command("复制")
                    KeyEvent.KEYCODE_X -> session.command("剪切")
                    KeyEvent.KEYCODE_V -> session.command("粘贴")
                    KeyEvent.KEYCODE_A -> session.clip?.let {session.range=audio.Span(it.start,it.end)}
                    else -> return super.dispatchKeyEvent(event)
                } else return super.dispatchKeyEvent(event)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}

private val night = darkColorScheme(
    primaryContainer=Color(0xFF005045),onPrimaryContainer=Color(0xFF9CF3E0),
    secondary=Color(0xFFB1CCC5),onSecondary=Color(0xFF1D3530),
    onSurfaceVariant=Color(0xFFBEC9C5),outline=Color(0xFF889490),outlineVariant=Color(0xFF3F4946),
    surfaceVariant=Color(0xFF3F4946),surfaceContainerLowest=Color(0xFF0A100F),surfaceContainerLow=Color(0xFF181E1D),
    surfaceContainer=Color(0xFF1C2221),surfaceContainerHigh=Color(0xFF272D2B),surfaceContainerHighest=Color(0xFF323836),
    surfaceTint=Color(0xFF77DAC6),
    primary = Color(0xFF77DAC6), onPrimary = Color(0xFF00382F),
    secondaryContainer = Color(0xFF154D44), onSecondaryContainer = Color(0xFFBCEDE2),
    surface = Color(0xFF101514), background = Color(0xFF101514),
    onSurface = Color(0xFFDFE4E1), onBackground = Color(0xFFDFE4E1),
    tertiary = Color(0xFFFFB77D), error = Color(0xFFFFB4AB)
)
private val day = lightColorScheme(
    primaryContainer=Color(0xFF9CF3E0),onPrimaryContainer=Color(0xFF00201B),
    secondary=Color(0xFF48635D),onSecondary=Color.White,
    onSurfaceVariant=Color(0xFF3F4946),outline=Color(0xFF6F7976),outlineVariant=Color(0xFFBEC9C5),
    surfaceVariant=Color(0xFFDAE5E0),surfaceContainerLowest=Color.White,surfaceContainerLow=Color(0xFFF0F5F2),
    surfaceContainer=Color(0xFFEAF0EC),surfaceContainerHigh=Color(0xFFE4EAE6),surfaceContainerHighest=Color(0xFFDEE5E1),
    surfaceTint=Color(0xFF006B5E),
    primary = Color(0xFF006B5E), onPrimary = Color.White,
    secondaryContainer = Color(0xFFBCEDE2), onSecondaryContainer = Color(0xFF00382F),
    surface = Color(0xFFF7FAF9), background = Color(0xFFF7FAF9),
    onSurface = Color(0xFF171D1C), onBackground = Color(0xFF171D1C),
    tertiary = Color(0xFF8D4300), error = Color(0xFFBA1A1A)
)

@Composable
fun Studio(s: Session) {
    val nav = rememberNavController()
    val back by nav.currentBackStackEntryAsState()
    var about by rememberSaveable { mutableStateOf(false) }
    val pages = listOf("项目", "编辑", "多轨")
    val current = back?.destination?.route ?: pages.first()
    LaunchedEffect(current) { s.commandSheet="";s.activePage=current }
    fun go(page: String) {
        if(page==current) return
        nav.navigate(page) { popUpTo(pages.first()); launchSingleTop = true }
    }
    LaunchedEffect(s.openEditor) {
        if(s.openEditor) {
            s.openEditor=false
            go(if(!s.singleClip && s.project.tracks.size>1)"多轨" else "编辑")
            s.singleClip=false
        }
    }
    val dark=isSystemInDarkTheme()
    val scheme=if(s.dynamicColors && android.os.Build.VERSION.SDK_INT>=31) {
        if(dark)dynamicDarkColorScheme(s.app) else dynamicLightColorScheme(s.app)
    } else if(dark) night else day
    MaterialTheme(colorScheme = scheme) {
        BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            val wide = maxWidth >= 600.dp
            Scaffold(bottomBar = {
                if (!wide) NavigationBar {
                    pages.forEachIndexed { i, p ->
                        NavigationBarItem(current == p, { go(p) }, { PageIcon(i) }, label = { Text(tr(p)) })
                    }
                }
            }) { padding ->
                Row(Modifier.fillMaxSize().padding(padding)) {
                    if (wide) NavigationRail {
                        pages.forEachIndexed { i, p ->
                            NavigationRailItem(current == p, { go(p) }, { PageIcon(i) }, label = { Text(tr(p)) })
                        }
                    }
                    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text("AudioMass", Modifier.clip(MaterialTheme.shapes.medium)
                                .clickable(role=Role.Button,onClickLabel=tr("关于")) { about=true }
                                .heightIn(min=48.dp).wrapContentHeight().padding(end=4.dp),
                                maxLines=1, style=MaterialTheme.typography.titleLarge)
                            Spacer(Modifier.weight(1f))
                            IconButton(s::undo,enabled=s.undoCount>0) { Symbol(R.drawable.ms_undo,tr("撤销")) }
                            IconButton(s::redo,enabled=s.redoCount>0) { Symbol(R.drawable.ms_redo,tr("重做")) }
                            LanguageMenu(s) { about=true }
                        }
                        NavHost(nav, pages.first(), Modifier.weight(1f),
                            enterTransition={fadeIn(tween(210,90))+scaleIn(tween(210,90,LinearOutSlowInEasing),initialScale=.96f)},
                            exitTransition={fadeOut(tween(90,easing=FastOutLinearInEasing))}) {
                            composable("项目") { Home(s,::go) }
                            composable("编辑") { Editor(s,false) }
                            composable("多轨") { Editor(s,true) }
                        }
                    }
                }
            }
        }
        if (about) AboutScreen { about = false }
        if (s.busy.isNotEmpty()) AlertDialog(onDismissRequest = {},title={ Text(s.busy) },
            text={ Column(Modifier.verticalScroll(rememberScrollState())) {
                if(s.recording) Text(time(s.recorded),style=MaterialTheme.typography.headlineLarge,color=MaterialTheme.colorScheme.error)
                if(s.recording) {
                    val cs=MaterialTheme.colorScheme
                    Canvas(Modifier.fillMaxWidth().height(88.dp).background(cs.surfaceVariant)) {
                        val history=s.recordingWave
                        val step=size.width/history.size
                        for((i,v) in history.withIndex()) {
                            val h=maxOf(1f,v.coerceIn(0f,1f)*size.height/2)
                            drawLine(if(v>.98f)cs.error else cs.primary,
                                androidx.compose.ui.geometry.Offset(i*step,size.height/2-h),
                                androidx.compose.ui.geometry.Offset(i*step,size.height/2+h),step*.8f)
                        }
                    }
                    Text(s.recordRoute,style=MaterialTheme.typography.bodySmall)
                    if(s.cueMessage.isNotEmpty())Text(s.cueMessage,style=MaterialTheme.typography.bodySmall)
                    TextButton({s.recordPaused=!s.recordPaused}) {
                        Text(if(s.recordPaused)bilingual("继续录音","Resume") else tr("暂停"))
                    }
                    Text(tr("麦克风电平"))
                    LinearProgressIndicator(progress={if(s.recordPaused)0f else s.inputPeak.coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth(),
                        color=if(s.inputPeak>.98f)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                } else LinearProgressIndicator(Modifier.fillMaxWidth())
            } },
            confirmButton={
                if(s.recording) Button({s.recording=false}) { Text(tr("停止并保留")) }
                else TextButton(s::cancel) { Text(tr("取消")) }
            },dismissButton={ if(s.recording) TextButton(s::cancel) { Text(tr("放弃录音")) } })
        AnimatedVisibility(s.status.isNotBlank(),enter=fadeIn(),exit=fadeOut()) {
            val message=s.status
            LaunchedEffect(message) { kotlinx.coroutines.delay(2400); if (s.status==message) s.status="" }
            Box(Modifier.fillMaxSize(),contentAlignment=Alignment.BottomCenter) {
                Snackbar(Modifier.navigationBarsPadding().padding(bottom=if (current=="项目") 88.dp else 198.dp,start=12.dp,end=12.dp),
                    dismissAction={IconButton({s.status=""}){Symbol(R.drawable.ms_close,tr("关闭"))}}) { Text(message) }
            }
        }
    }
}

@Composable
private fun LanguageMenu(s:Session,about:()->Unit) {
    var open by remember {mutableStateOf(false)}
    val context=LocalContext.current
    val prefs=remember {context.getSharedPreferences("settings",0)}
    val language=prefs.getString("language","system")
    Box {
        IconButton({open=true}) { Symbol(R.drawable.ms_settings,bilingual("设置与语言","Settings and language")) }
        DropdownMenu(expanded=open,onDismissRequest={open=false}) {
            for((code,name) in listOf("system" to bilingual("跟随系统","System default"),"zh" to "简体中文","en" to "English")) {
                DropdownMenuItem(text={Text(name)},trailingIcon={if(code==language)Symbol(R.drawable.ms_check)},onClick={
                    open=false
                    if(code!=language) {
                        prefs.edit().putString("language",code).apply()
                        s.status="";s.commandSheet=""
                        (context as? MainActivity)?.recreate()
                    }
                })
            }
            HorizontalDivider()
            if (android.os.Build.VERSION.SDK_INT>=31) {
                DropdownMenuItem(text={Text(bilingual("动态配色","Dynamic colors"))},
                    trailingIcon={Switch(s.dynamicColors,null)},onClick={
                        s.dynamicColors=!s.dynamicColors
                        prefs.edit().putBoolean("dynamic",s.dynamicColors).apply()
                    })
            }
            DropdownMenuItem(text={Text(tr("关于")+" AudioMass")},onClick={open=false;about()})
        }
    }
}

@Composable
private fun PageIcon(index: Int) {
    Symbol(when(index) {
        0 -> R.drawable.ms_folder
        1 -> R.drawable.ms_graphic_eq
        else -> R.drawable.ms_view_timeline
    })
}
