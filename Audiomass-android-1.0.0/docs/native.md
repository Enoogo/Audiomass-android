# 1.1.0 原生库与重新构建

Android 界面、会话、音轨模型和渲染引擎使用 Kotlin。仅 MP3 写入和人声降噪通过 JNI 调用两个固定版本的开源库。以下链接与 tools/prepare-native.ps1 一致。

| 组件 | 来源与许可证 | 采用理由 | 替代方案 |
| --- | --- | --- | --- |
| LAME | [lameproject/lame 1f5cc94](https://github.com/lameproject/lame/tree/1f5cc9487284d5950343aa5d4f70de433468070a) · [GNU Library GPL v2](https://github.com/lameproject/lame/blob/1f5cc9487284d5950343aa5d4f70de433468070a/COPYING) | 不依赖设备是否提供 MP3 编码器。单独构建为 libmp3lame.so，未修改上游源文件。 | 只使用 MediaCodec 会在部分设备上失去 MP3 导出。 |
| RNNoise | [xiph/rnnoise v0.1.1](https://github.com/xiph/rnnoise/tree/6cbfd53eb348a8d394e0757b4025c6ded34eb2b6) · [BSD-3-Clause](https://github.com/xiph/rnnoise/blob/6cbfd53eb348a8d394e0757b4025c6ded34eb2b6/COPYING) | 使用此版本随附的 rnn_data.c 在本地处理 48 kHz 语音，补偿一帧分析延迟。 | 使用噪声门，无法达到相同的语音分离效果。 |
| Android NDK 28.2.13676358 与 CMake 3.22.1 | [Android SDK 条款](https://developer.android.com/studio/terms)及工具所附许可，[CMake BSD-3-Clause](https://cmake.org/licensing/) | 编译和链接 C 实现，仅用于开发环境。 | ndk-build 可替代 CMake。纯 Kotlin 编码和降噪需另选实现。 |

LAME 主页为 [lame.sourceforge.io](https://lame.sourceforge.io/)。库版权与许可文本随 APK 提供，见“关于”。APK 使用动态链接的 libmp3lame.so，允许为自身使用修改及为调试这些修改进行逆向工程。应用源代码、CMake 配置和 JNI 桥接文件均在版本标签下公开，便于替换、调试及重新链接。

## 构建步骤

1. 使用 JDK 17、Gradle 8.13、Android SDK 35 和 Build Tools 35.0.0。通过 SDK Manager 安装 `ndk;28.2.13676358` 及 `cmake;3.22.1`。设置对应的 JAVA_HOME、ANDROID_HOME。
2. 在版本目录用 PowerShell 运行 `./tools/prepare-native.ps1 -native D:/AndroidDevelopment/AudioMass-native`。该脚本用 Git 获取固定提交，仅检出编译和许可需要的目录。也可以使用 Release 随附的两个源码包，分别解压为该目录内的 lame 与 rnnoise 子目录，保留 COPYING。
3. 如需替换 LAME，在该目录修改或放入兼容的 LAME 源文件，保留 include/lame.h 和 libmp3lame 目录。CMake 配置与 config.h 在 app/src/main/cpp 中。
4. 运行 `gradle :audio-core:test assembleDebug -PaudioDeps=D:/AndroidDevelopment/AudioMass-native`。其他操作系统也可通过 audioDeps 指定自己的绝对路径。需要重新链接时可先执行 Gradle clean。
5. 通过自己的签名安装自编译版本。若设备已有不同签名的应用，先导出工程备份，或改用不同的 applicationId。官方 APK 的私钥不参与源码分发。
