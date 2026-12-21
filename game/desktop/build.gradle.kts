plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

group = "com.yourgame"
version = "0.1.0"

kotlin {
    jvmToolchain(17)
}

application {
    mainClass.set("com.yourgame.desktop.DesktopLauncherKt")
}

tasks.named<JavaExec>("run") {
    // Gdx.files.internal() resolves against the working dir on desktop; Android reads the same folder from the APK.
    workingDir = rootProject.file("game/android/src/main/assets")
    val profile = project.findProperty("server")?.toString() ?: "render"
    val url = project.findProperty("serverUrl")?.toString()
        ?: mapOf("render" to "wss://strifelands-dev.onrender.com/ws", "local" to "ws://localhost:8080/ws",
                 "emulator" to "ws://10.0.2.2:8080/ws")[profile]
        ?: error("Unknown -Pserver=$profile (render | local | emulator)")
    jvmArgs("-DserverUrl=$url")
    // Dev preview (scripted battle, no server):  ./gradlew :game:desktop:run -Ppreview
    if (project.hasProperty("preview")) jvmArgs("-Dpreview=true")
    // Card art export:  ./gradlew :game:desktop:run -Pcardart=<output dir>
    project.findProperty("cardart")?.let { jvmArgs("-Dcardart=$it") }
    // Menu screenshot (dev):  -Pmenushot=<png path> [-Pmenutab=DECK] [-Pmenumode=BOT]
    for (k in listOf("menushot", "menutab", "menumode", "resultshot")) project.findProperty(k)?.let { jvmArgs("-D$k=$it") }
    project.findProperty("preview.overlay")?.let { jvmArgs("-Dpreview.overlay=$it") }
    project.findProperty("preview.overtime")?.let { jvmArgs("-Dpreview.overtime=$it") }
    project.findProperty("preview.viewer")?.let { jvmArgs("-Dpreview.viewer=$it") }
    project.findProperty("preview.script")?.let { jvmArgs("-Dpreview.script=$it") }
}

val libgdxVersion: String = libs.versions.libgdx.get()

dependencies {
    implementation(project(":game:core"))
    implementation(libs.libgdx.backend.desktop)
    implementation("com.badlogicgames.gdx:gdx-platform:$libgdxVersion:natives-desktop")
    implementation(libs.ktor.client.cio)
}
