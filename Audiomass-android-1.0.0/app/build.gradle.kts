plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
val depsRoot = file(providers.gradleProperty("audioDeps").orElse("D:/AndroidDevelopment/AudioMass-native").get())
android {
    ndkVersion = "28.2.13676358"
    externalNativeBuild.cmake {
        path = file("src/main/cpp/CMakeLists.txt")
        version = "3.22.1"
    }
    namespace = "io.github.enoogo.audiomass"
    compileSdk = 35
    defaultConfig {
        applicationId = "io.github.enoogo.audiomass"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "1.2.0"
        externalNativeBuild.cmake {
            arguments += "-DAUDIO_DEPS=" + depsRoot.invariantSeparatorsPath
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    val signingPath = System.getenv("AUDIOMASS_STORE")
    if (signingPath != null) {
        signingConfigs.create("localRelease") {
            storeFile = file(signingPath)
            storePassword = System.getenv("AUDIOMASS_PASSWORD")
            keyAlias = "audiomass"
            keyPassword = storePassword
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("localRelease")
    }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":audio-core"))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}
val notices = tasks.register<Copy>("copyNotices") {
    from(depsRoot.resolve("lame/COPYING")) { rename { "LAME-LGPL.txt" } }
    from(depsRoot.resolve("rnnoise/COPYING")) { rename { "RNNoise-BSD.txt" } }
    from(rootDir) { include("LICENSE", "THIRD_PARTY_NOTICES.md", "NOTICE.md") }
    into(layout.buildDirectory.dir("generated/notices"))
}
android.sourceSets["main"].assets.srcDir(notices)
tasks.named("preBuild").configure { dependsOn(notices) }
tasks.register<Copy>("deliverApk") {
    dependsOn("assembleRelease")
    from(layout.buildDirectory.dir("outputs/apk/release")) { include("app-release.apk") }
    into(providers.gradleProperty("deliveryDir").orElse(rootProject.layout.projectDirectory.dir("delivery").asFile.path))
    rename { "AudioMass-Android-1.2.0.apk" }
}
