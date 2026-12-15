package io.github.enoogo.audiomass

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
        }
        super.onStop()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { Studio(session) }
        if(savedInstanceState==null) receive(intent)
    }
    @Suppress("DEPRECATION")
    private fun receive(input:Intent) {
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
                KeyEvent.KEYCODE_SPACE -> session.toggle()
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> session.toggle()
                KeyEvent.KEYCODE_MOVE_HOME -> session.seek(0)
                KeyEvent.KEYCODE_MOVE_END -> session.seek(session.project.duration)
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
    primary = Color(0xFF77DAC6), onPrimary = Color(0xFF00382F),
    secondaryContainer = Color(0xFF154D44), onSecondaryContainer = Color(0xFFBCEDE2),
    surface = Color(0xFF101514), background = Color(0xFF101514),
    onSurface = Color(0xFFDFE4E1), onBackground = Color(0xFFDFE4E1),
    tertiary = Color(0xFFFFB77D), error = Color(0xFFFFB4AB)
)
private val day = lightColorScheme(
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
    var about by remember { mutableStateOf(false) }
    val pages = listOf("项目", "编辑", "多轨")
    val current = back?.destination?.route ?: pages.first()
    LaunchedEffect(current) { s.commandSheet="";s.activePage=current }
    fun go(page: String) {
        nav.navigate(page) { popUpTo(pages.first()); launchSingleTop = true }
    }
    LaunchedEffect(s.openEditor) {
        if(s.openEditor) {
            s.openEditor=false
            go(if(s.project.tracks.size>1)"多轨" else "编辑")
        }
    }
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) night else day) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 600.dp
            Scaffold(bottomBar = {
                if (!wide) NavigationBar {
                    pages.forEachIndexed { i, p ->
                        NavigationBarItem(current == p, { go(p) }, { PageIcon(i) }, label = { Text(p) })
                    }
                }
            }) { padding ->
                Row(Modifier.padding(padding)) {
                    if (wide) NavigationRail {
                        pages.forEachIndexed { i, p ->
                            NavigationRailItem(current == p, { go(p) }, { PageIcon(i) }, label = { Text(p) })
                        }
                    }
                    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text("AudioMass", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                            TextButton(s::undo,enabled=s.undoCount>0) { Text("撤销") }
                            TextButton(s::redo,enabled=s.redoCount>0) { Text("重做") }
                            TextButton({ about = true }) { Text("关于") }
                        }
                        NavHost(nav, pages.first(), Modifier.weight(1f)) {
                            composable("项目") { Home(s,::go) }
                            composable("编辑") { Editor(s,false) }
                            composable("多轨") { Editor(s,true) }
                        }
                    }
                }
            }
        }
        if (about) Notices { about = false }
        if (s.busy.isNotEmpty()) AlertDialog(onDismissRequest = {},title={ Text(s.busy) },
            text={ Column {
                if(s.recording) Text(time(s.recorded),style=MaterialTheme.typography.headlineLarge,color=MaterialTheme.colorScheme.error)
                if(s.recording) {
                    Text("麦克风电平")
                    LinearProgressIndicator(progress={s.inputPeak},modifier=Modifier.fillMaxWidth(),
                        color=if(s.inputPeak>.98f)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                } else LinearProgressIndicator(Modifier.fillMaxWidth())
            } },
            confirmButton={
                if(s.recording) Button({s.recording=false}) { Text("停止并保留") }
                else TextButton(s::cancel) { Text("取消") }
            },dismissButton={ if(s.recording) TextButton(s::cancel) { Text("放弃录音") } })
        if (s.status.isNotBlank()) {
            LaunchedEffect(s.status) { kotlinx.coroutines.delay(3600); s.status="" }
            Box(Modifier.fillMaxSize(),contentAlignment=androidx.compose.ui.Alignment.TopCenter) {
                Snackbar(Modifier.statusBarsPadding().padding(top=48.dp,start=12.dp,end=12.dp)) { Text(s.status) }
            }
        }
    }
}

@Composable
private fun PageIcon(index: Int) {
    val tint = LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        val u = size.width / 24
        if (index == 1) {
            listOf(6,14,20,8,16,10).forEachIndexed { i, h ->
                drawLine(tint, androidx.compose.ui.geometry.Offset((2+i*4)*u, (12-h/2)*u),
                    androidx.compose.ui.geometry.Offset((2+i*4)*u,(12+h/2)*u), 2*u)
            }
        } else {
            val rects = if (index == 0) listOf(listOf(2,4,9,4),listOf(2,7,20,13))
                else listOf(listOf(2,3,15,4),listOf(7,10,15,4),listOf(2,17,12,4))
            rects.forEach { (x,y,w,h) ->
                drawRect(tint, androidx.compose.ui.geometry.Offset(x*u,y*u), androidx.compose.ui.geometry.Size(w*u,h*u))
            }
        }
    }
}

@Composable
private fun Notices(close: () -> Unit) {
    val context = LocalContext.current
    val info = remember {
        listOf("LICENSE", "THIRD_PARTY_NOTICES.md", "NOTICE.md", "LAME-LGPL.txt", "RNNoise-BSD.txt").joinToString("\n\n") {
            runCatching { context.assets.open(it).bufferedReader().use { reader -> reader.readText() } }.getOrDefault("")
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text("AudioMass 1.1.0") },
        text = { SelectionContainerText("原作 github.com/pkalogiros/audiomass\n安卓版本 github.com/Enoogo/Audiomass-android\n\n" + info) },
        confirmButton = { TextButton(close) { Text("关闭") } })
}

@Composable
private fun SelectionContainerText(value: String) {
    androidx.compose.foundation.text.selection.SelectionContainer {
        Text(value, Modifier.verticalScroll(rememberScrollState()))
    }
}
