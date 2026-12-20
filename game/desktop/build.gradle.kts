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
    val url = project.findProperty("serverUrl")?.toString() ?: "ws://localhost:8080/ws"
    jvmArgs("-DserverUrl=$url")
    // Dev preview (scripted battle, no server):  ./gradlew :game:desktop:run -Ppreview
    if (project.hasProperty("preview")) jvmArgs("-Dpreview=true")
    project.findProperty("preview.script")?.let { jvmArgs("-Dpreview.script=$it") }
}

val libgdxVersion: String = libs.versions.libgdx.get()

dependencies {
    implementation(project(":game:core"))
    implementation(libs.libgdx.backend.desktop)
    implementation("com.badlogicgames.gdx:gdx-platform:$libgdxVersion:natives-desktop")
    implementation(libs.ktor.client.cio)
}
