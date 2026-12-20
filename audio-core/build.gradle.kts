plugins { id("org.jetbrains.kotlin.jvm") }
kotlin { jvmToolchain(17) }
dependencies { testImplementation("junit:junit:4.13.2") }
tasks.test { testLogging { events("passed", "failed", "skipped"); showStandardStreams = true } }
tasks.test {
    inputs.property("upstreamCheck",System.getenv("AUDIOMASS_WEB_CODEC").orEmpty())
    System.getenv("AUDIOMASS_WEB_CODEC")?.let { inputs.file(it) }
}

tasks.register<JavaExec>("benchmark") {
    group = "verification"
    dependsOn(tasks.testClasses)
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("audio.RenderBenchmark")
    maxHeapSize = "256m"
}
