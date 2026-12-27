plugins {
    kotlin("jvm")
    application
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

application {
    mainClass.set("world.core.tools.FrameDump")
}

/**
 * 出图任务：不依赖 Android 与设备，在纯 JVM 上用 Java2D 把世界渲染成 PNG。
 * CI 与本地都可以执行：./gradlew :core:frames
 */
tasks.register<JavaExec>("frames") {
    group = "verification"
    description = "Render headless preview frames of the world to build/frames"
    mainClass.set("world.core.tools.FrameDump")
    classpath = sourceSets["main"].runtimeClasspath
    systemProperty("java.awt.headless", "true")
    args = listOf(layout.buildDirectory.dir("frames").get().asFile.absolutePath)
}

tasks.register<JavaExec>("pv") {
    group = "verification"
    description = "Render the shape-field promo frames to build/pv"
    mainClass.set("world.core.tools.PvRender")
    classpath = sourceSets["main"].runtimeClasspath
    systemProperty("java.awt.headless", "true")
    args = listOf(layout.buildDirectory.dir("pv").get().asFile.absolutePath)
}

tasks.test {
    useJUnit()
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}