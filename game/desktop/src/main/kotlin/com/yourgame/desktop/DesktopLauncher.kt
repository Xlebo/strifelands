package com.yourgame.desktop

import com.badlogic.gdx.Files
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import com.yourgame.StrifelandsGame

fun main() {
    val config = Lwjgl3ApplicationConfiguration().apply {
        setTitle("Strifelands")
        setWindowIcon(Files.FileType.Classpath, "icons/icon_128.png", "icons/icon_64.png", "icons/icon_32.png", "icons/icon_16.png")
        setWindowedMode(480, 854)
        setResizable(false)
        setForegroundFPS(60)
        setBackBufferConfig(8, 8, 8, 8, 16, 0, 4)   // 4x MSAA keeps the low-poly edges clean
    }
    val serverUrl = System.getProperty("serverUrl", "wss://strifelands-dev.onrender.com/ws")
    val preview = System.getProperty("preview") != null || System.getProperty("cardart") != null
    Lwjgl3Application(StrifelandsGame(serverUrl, preview), config)
}
