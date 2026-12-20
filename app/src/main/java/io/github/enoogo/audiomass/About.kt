package io.github.enoogo.audiomass

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import audio.*
import kotlinx.coroutines.*

private const val REPO="https://github.com/Enoogo/Audiomass-android"

@Composable
internal fun AboutScreen(close:()->Unit) {
    val context = LocalContext.current
    var notices by rememberSaveable { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown=true }
    fun browse(link:String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
        } catch (_: android.content.ActivityNotFoundException) {
            android.widget.Toast.makeText(context,bilingual("未安装浏览器","No browser installed"),android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    Dialog(onDismissRequest={if(notices) notices=false else close()}) {
        Surface(shape=MaterialTheme.shapes.extraLarge,color=MaterialTheme.colorScheme.surfaceContainerHigh) {
            AnimatedContent(targetState=notices,label="Licences") { showLicenses ->
                if(showLicenses) {
                    Column(Modifier.fillMaxWidth().padding(20.dp)) {
                        Text(bilingual("许可与致谢","Licenses & credits"),style=MaterialTheme.typography.titleLarge)
                        val names=remember { listOf("LICENSE","THIRD_PARTY_NOTICES.md","NOTICE.md","LAME-LGPL.txt",
                            "RNNoise-BSD.txt","libsndfile.txt","ogg.txt","opus.txt","vorbis.txt","flac.txt","gsm.txt",
                            "signalsmith-stretch-MIT.txt","linear-MIT.txt") }
                        var name by rememberSaveable { mutableStateOf(names.first()) }
                        var expanded by remember { mutableStateOf(false) }
                        Box {
                            OutlinedButton({expanded=true}) {
                                Text(name)
                                Symbol(R.drawable.ms_arrow_drop_down)
                            }
                            DropdownMenu(expanded,{expanded=false}) {
                                names.forEach { file ->
                                    DropdownMenuItem(text={Text(file)},onClick={expanded=false;name=file})
                                }
                            }
                        }
                        val content by produceState("",name) {
                            value=withContext(Dispatchers.IO) {
                                try { context.assets.open(name).bufferedReader().use { it.readText() } }
                                catch(e:java.io.IOException) { e.message ?: tr("无法完成操作") }
                            }
                        }
                        Box(Modifier.weight(1f,fill=false)) {
                            key(name) {
                                SelectionContainer {
                                    Text(content,Modifier.verticalScroll(rememberScrollState()),style=MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        TextButton({notices=false}) {Text(tr("返回"))}
                    }
                } else {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        AnimatedVisibility(shown,enter=fadeIn(tween(240))+scaleIn(tween(300,easing=LinearOutSlowInEasing),initialScale=.8f)) {
                            Image(painterResource(R.drawable.ic_launcher),null,Modifier.size(128.dp))
                        }
                        Text("AudioMass",style=MaterialTheme.typography.headlineMedium)
                        Text("© 2026 Enoogo",style=MaterialTheme.typography.bodyLarge)
                        Text("MIT License   ·   v"+BuildConfig.VERSION_NAME,
                            color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodyMedium)
                        Button({browse(REPO)}) {
                            Symbol(R.drawable.ms_open_in_new)
                            Spacer(Modifier.width(8.dp))
                            Text(bilingual("GitHub 仓库","GitHub repository"))
                        }
                        SelectionContainer { Text("Enoogo/Audiomass-android",style=MaterialTheme.typography.labelMedium) }
                        HorizontalDivider()
                        TextButton({browse("https://github.com/pkalogiros/AudioMass")}) {
                            Text(bilingual("原作 · Pantelis Kalogiros","Original · Pantelis Kalogiros"))
                        }
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                            TextButton({notices=true}){Text(bilingual("许可与致谢","Licenses & credits"))}
                            TextButton(close){Text(tr("关闭"))}
                        }
                    }
                }
            }
        }
    }
}
