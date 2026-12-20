package io.github.enoogo.audiomass

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import audio.*

@Composable
internal fun TuningPanel(fx: Effect, tuning: Tuning, change: (Tuning)->Unit) {
    when(fx) {
        Effect.TUNE -> {
            Text(bilingual("适合单声部人声或乐器。约 60–1200 Hz，跳过无稳定音高的片段。",
                "Use a solo voice or instrument, about 60–1200 Hz. Unvoiced passages are skipped."),
                style=MaterialTheme.typography.bodySmall)
            val labels = listOf(bilingual("半音阶","Chromatic"),bilingual("大调","Major"),
                bilingual("自然小调","Natural minor"),bilingual("五声音阶","Major pentatonic"))
            Tools {
                Scale.entries.forEachIndexed { i,scale ->
                    FilterChip(tuning.scale==scale,{change(tuning.copy(scale=scale))},{Text(labels[i])})
                }
            }
            if (tuning.scale!=Scale.CHROMATIC) {
                Text(bilingual("主音","Root note"))
                Tools {
                    listOf("C","C♯","D","E♭","E","F","F♯","G","A♭","A","B♭","B").forEachIndexed { i,n ->
                        FilterChip(tuning.root==i,{change(tuning.copy(root=i))},{Text(n)})
                    }
                }
            }
            Adjust("A4 · Hz",tuning.concertA,400f..480f){ change(tuning.copy(concertA=it)) }
            Adjust(bilingual("校正时间 ms","Response ms"),tuning.responseMs,0f..500f){ change(tuning.copy(responseMs=it)) }
        }
        Effect.SPECTRAL -> Text(bilingual("改变时长，保留音高。1.5 倍会把 6 秒缩短到 4 秒。",
            "Change duration at the original pitch. 1.5× turns 6 seconds into 4."))
        else -> Text(bilingual("时长不变。升高 12 个半音就是一个八度。","Duration stays fixed. +12 semitones is one octave."))
    }
    if (fx!=Effect.SPECTRAL) {
        ToggleRow(bilingual("保留共振峰","Preserve formants"),tuning.preserve) { change(tuning.copy(preserve=it)) }
        Adjust(bilingual("共振峰 · 半音","Formant shift"),tuning.formants,-12f..12f){change(tuning.copy(formants=it))}
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MultibandPanel(d: Dynamics, change: (Dynamics)->Unit) {
    var selected by remember { mutableIntStateOf(0) }
    Text(bilingual("分频点","Crossovers"),style=MaterialTheme.typography.titleMedium)
    Adjust(bilingual("低 / 中 · Hz","Low / mid · Hz"),d.lowHz,60f..800f) { change(d.copy(lowHz=it)) }
    Adjust(bilingual("中 / 高 · Hz","Mid / high · Hz"),d.highHz,1000f..12000f) { change(d.copy(highHz=it)) }
    val labels = listOf(bilingual("低频","Low"),bilingual("中频","Mid"),bilingual("高频","High"))
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        labels.forEachIndexed { i,n ->
            SegmentedButton(selected=selected==i,onClick={selected=i},shape=SegmentedButtonDefaults.itemShape(i,3)) { Text(n) }
        }
    }
    val b = d.bands[selected]
    fun setBand(v: BandControl) = change(d.copy(bands=d.bands.toMutableList().apply { set(selected,v) }))
    key(selected) {
        Adjust(bilingual("阈值 dB","Threshold dB"),b.threshold,-60f..0f) { setBand(b.copy(threshold=it)) }
        Adjust(bilingual("压缩比","Ratio"),b.ratio,1f..20f) { setBand(b.copy(ratio=it)) }
        Adjust(bilingual("补偿 dB","Makeup dB"),b.makeup,-18f..18f) { setBand(b.copy(makeup=it)) }
    }
    HorizontalDivider(Modifier.padding(vertical=4.dp))
    Text(bilingual("共用时间参数","Shared timing"),style=MaterialTheme.typography.titleMedium)
}
