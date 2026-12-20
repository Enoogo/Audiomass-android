# AudioMass Android 1.4.0 验收报告

**测试日期 2026-12-19 至 2026-12-20 · versionCode 5**　[用户指南](../README.md) · [技术手册](technical.md) · [APK 下载](https://github.com/Enoogo/Audiomass-android/releases/download/v1.4.0/AudioMass-Android-1.4.0.apk)

## 发布包

| 项目 | 结果 |
| --- | --- |
| 应用 ID | `io.github.enoogo.audiomass` |
| 系统 | 最低 API 26，编译与目标 API 35 |
| ABI | arm64-v8a、armeabi-v7a、x86、x86_64 |
| APK | AudioMass-Android-1.4.0.apk，18,035,203 字节 |
| 文件 SHA-256 | `9b20fa1ab5d08a1bc4d6616ebdef71b71fb12cf616e5c88b86827e84421dd626` |
| 签名 | v2 验证通过，证书 SHA-256 与 1.3.0 相同，为 `436a0ebb34b460528a032158caa8a2dcf911629150f76357e277994eec0f78a1` |
| 对齐与构建 | zipalign -c -P 16 4、lintVitalRelease、assembleRelease、assembleReleaseAndroidTest 通过 |

## JVM

原版测试 47 项。新版 **60 项通过**，包括新增的随机乱序与嵌套剪辑精确比对、音高与音阶、降位保持、分频平坦度、跨块状态一致性、旧预设解码、取消清理、布局迁移、选区吸附、指标窗口与工程双向交换。

AMSS 互操作启用了 `AUDIOMASS_WEB_CODEC`，执行 [21f5ee1 的原始编解码器](https://github.com/pkalogiros/AudioMass/blob/21f5ee1362a47be6f0dbe6e4969a15e43d21b044/src/amss-format.js)。Android 输出经 Web 解码验证后，由 Web 增加单声道素材、修改节拍和轨道，再经 Kotlin 读回验证。测试中替代了浏览器的 AudioBuffer 和 Blob 下载环境。没有宣称对所有历史文件版本、浏览器音频输出、长文件时间精度做过穷尽验证。

## Android 设备测试

Android 15 API 35 x86_64 模拟器。录音采用虚拟输入，未连接物理麦克风。通过 adb 安装 v1.3.0 保存八秒双轨草稿和增益预设，使用同一证书的 1.4.0 工程覆盖安装，复核旧轨道、预设、语言迁移和工具排序。测试过程中一度将“分割”放到一级，重启并切到英语后仍位于工具栏，再用设置恢复默认。

- **音高和时间。** 432 Hz、左右幅度比 2 比 1 的样本，从第 8 帧截取 96,009 帧。降八度后测得 216 Hz，升八度后测得 865 Hz，100% 校正后测得 440 Hz，三者输出都为 96,009 帧。速度 0.5 倍得到 192,018 帧，1.35 倍得到 71,118 帧，二者过零计数均为 433 Hz。取中间 1 秒正向过零计数，允许小于 4 Hz 的误差。校验 RMS 和声道能量比例，取消后临时文件集合不变。
- **22 组编码回读。** WAV、FLAC、MP3、M4A、AIFF、OGG、Opus、PCM、AU、CAF、W64 各测单声道和立体声，1 秒样本回读均为 48,000 帧。验证左右 440 与 880 Hz 的相关幅度和串音。可选 44.1 kHz 的格式使用单声道 44.1 kHz，其他用 48 kHz。
- **31 份外部素材。** 原有 17 个 FFmpeg 样本包括 3GP、AAC、AIFF、AMR、AU、CAF、CAF 中的 ALAC、FLAC、M4A、MP3、MP4、OGG、Opus、SF、VOC、W64、WAV。另用 Python SoundFile 0.13.1 和 libsndfile 1.2.2 生成 AIF、AIFC、HTK、IFF、MAT4、MAT5、PAF、PCM、PVF、RAW、SD2、SND、SVX、XI。逐个验证时长与过零频率。带压缩延迟的外部输入容许时长误差小于 5,000 帧。14 项新增输入均为 48,000 帧。SD2 使用配套资源分支与大端 24 位数据，另外验证幅值。
- **录音。** 实际添加桌面 2×1 快速录音组件，点击后首次申请麦克风权限，选单次授权，在前台暂停、继续、停止并保留。确认独立草稿和录音导出弹窗，取消导出后仍可编辑原工程。此过程未使用电脑麦克风。
- **交互。** 实测横屏侧栏、竖屏底栏、切换语言、恢复默认工具、片段属性、双轨范围、剪切与删除的时间差异、实时频率分布、频谱图、示波器、矢量示波器、独立预设与关于页。截图见 [Pictures](../Pictures/)。
- **教程回读。** 按用户指南选择双轨示例的第 2 至 6 秒，实际通过系统文件选择器保存 WAV。FFprobe 回读 768,044 字节、双声道、48 kHz、16 位、192,000 帧、4 秒。
- **回收进程。** 初测时系统撤销一次性麦克风授权，导致文件选择期间进程结束，未保存的工程丢失。加入工作区快照和导出状态恢复后，重新选中第 2 至 6 秒，选择单声道 FLAC，进入系统文件选择器。通过 `adb shell am kill` 只结束测试应用的后台进程，确认旧 PID 消失。点保存后新进程恢复双轨与选区，FFprobe 回读单声道、48 kHz、192,000 帧、4 秒的 FLAC。

## 混音基准

运行 `gradle :audio-core:benchmark`。JDK 17.0.21，JVM 可见 14 个处理器，最大堆 256 MiB。四轨十分钟，每次 512 帧，预热 8,000 次后采集 20,000 次。固定合成输入，无文件系统读取。stride=1 顺序读取，stride=7919 用固定大步长循环跳转。下表单位为微秒每块。1.3.0 是独立副本加上相同测试程序的单次对照。1.4.0 展示五次单独运行的 P99，最后一列为这五个 P99 的中位数。

| 每轨片段和访问方式 | 1.3.0 | 第一次 | 第二次 | 第三次 | 第四次 | 第五次 | 1.4.0 中位数 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 顺序 | 6.4 | 6.0 | 4.6 | 4.1 | 8.3 | 6.4 | 6.0 |
| 1 跳转 | 6.9 | 6.1 | 4.6 | 4.8 | 8.3 | 6.4 | 6.1 |
| 1,500 顺序 | 17.9 | 6.1 | 8.2 | 5.1 | 7.8 | 5.2 | 6.1 |
| 1,500 跳转 | 17.1 | 7.6 | 11.7 | 5.3 | 9.6 | 5.7 | 7.6 |

四组累计样本校验值在前后版本相同。另一次与签名构建同批运行时，密集跳转 P99 为 28.8 微秒，最大单次 16.24 毫秒。不能把独立跑分的中位数作为系统的最坏耗时保证。随机重叠样本测试另外以朴素遍历逐帧比较，避免只靠校验和判断正确性。

**设备音频与界面需要分别测量。** 模拟器双轨示例从头播放，统计 750 块，读取和混音 P50 为 27.9 微秒、P95 为 110.4 微秒、P99 为 482.1 微秒，单次最大 22.90 毫秒，AudioTrack 记录欠载 0 次。最大值仍超过单块时长。统计见[模拟器界面读数](../Pictures/stats.png)。

同一模拟器使用软件图形后端，重置 gfxinfo 后播放 5.5 秒。1.3.0 绘制 119 帧，P95 为 29 ms、P99 为 36 ms。1.4.0 候选包绘制 153 帧，P95 为 32 ms、P99 为 40 ms。系统非 legacy 卡顿计数由 54/119 变为 85/153。单次试验无法证明界面更流畅，仍需在物理设备复测合成和显示耗时。

## 复现

先阅读[构建说明](native.md)。为重新生成样本选择空目录，指定 JDK、SDK 和原生源码，系统 PATH 中需有 FFmpeg、Node.js、Python、NumPy 与 SoundFile。Windows 示例使用 PowerShell。

```powershell
$env:AUDIOMASS_WEB_CODEC='D:/AndroidDevelopment/refs/audiomass-21f5ee1/src/amss-format.js'
$fixtures='D:/AndroidDevelopment/AudioMass-verify140'
./tools/prepare-fixtures.ps1 -Root $fixtures
python tools/legacy-fixtures.py $fixtures
gradle :audio-core:test :audio-core:benchmark :app:deliverApk :app:assembleReleaseAndroidTest -PtestRelease -PfixtureDir=$fixtures
adb -e install -r app/build/outputs/apk/release/app-release.apk
adb -e install -r -t app/build/outputs/apk/androidTest/release/app-release-androidTest.apk
adb -e shell am instrument -w io.github.enoogo.audiomass.test/io.github.enoogo.audiomass.CodecCheck
```

手动复现请使用自己的签名和隔离测试设备。没有外部测试目录时只运行内置样本，不能计入上述 31 份格式用例。验收以每项结果及 `INSTRUMENTATION_CODE: -1` 为准。未测试的范围包括实体 USB 声卡、厂商音频处理、超过 4 GiB 的连续录音、真实听感和闭源付费版全部历史版本的一一对测。
