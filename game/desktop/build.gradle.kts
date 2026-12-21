import java.net.HttpURLConnection
import java.net.URL

plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

evaluationDependsOn(":server")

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

// testRun: starts the server locally (unless one already answers on :8080), runs the desktop game against it
// (ws://localhost:8080/ws) and stops the server again when the window is closed.   ./gradlew :game:desktop:testRun
tasks.register<JavaExec>("testRun") {
    group = "application"
    description = "Runs the desktop game against a local server that this task starts (and stops) itself."
    val runTask = tasks.named<JavaExec>("run").get()
    classpath = runTask.classpath
    mainClass.set(runTask.mainClass)
    workingDir = rootProject.file("game/android/src/main/assets")
    jvmArgs("-DserverUrl=ws://localhost:8080/ws")
    dependsOn(":server:classes")
    val serverClasspath = project(":server").extensions.getByType<SourceSetContainer>()["main"].runtimeClasspath
    val javaBin = File(System.getProperty("java.home"), "bin/java").absolutePath
    var server: Process? = null

    fun healthy(): Boolean = try {
        (URL("http://localhost:8080/health").openConnection() as HttpURLConnection).run {
            connectTimeout = 500; readTimeout = 500; responseCode == 200
        }
    } catch (e: Exception) { false }

    doFirst {
        if (healthy()) {
            logger.lifecycle("testRun: a server already answers on :8080, using it")
        } else {
            logger.lifecycle("testRun: starting the local server ...")
            server = ProcessBuilder(javaBin, "-cp", serverClasspath.asPath, "com.yourgame.server.ApplicationKt")
                .redirectErrorStream(true)
                .redirectOutput(layout.buildDirectory.file("testRun-server.log").get().asFile)
                .start()
            val deadline = System.currentTimeMillis() + 30_000
            while (!healthy()) {
                check(server!!.isAlive) { "the server exited, see game/desktop/build/testRun-server.log" }
                check(System.currentTimeMillis() < deadline) { "the server did not answer /health within 30 s" }
                Thread.sleep(300)
            }
        }
    }
    doLast { server?.destroy() }
    // doLast does not run when the game fails: make sure the server never outlives the task.
    gradle.buildFinished { server?.destroy() }
}
