package com.yourgame.android

import android.os.Bundle
import com.badlogic.gdx.backends.android.AndroidApplication
import com.badlogic.gdx.backends.android.AndroidApplicationConfiguration
import com.yourgame.BuildConfig
import com.yourgame.StrifelandsGame

class AndroidLauncher : AndroidApplication() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initialize(StrifelandsGame(BuildConfig.SERVER_URL), AndroidApplicationConfiguration().apply {
            useImmersiveMode = true
            numSamples = 2   // MSAA for clean low-poly edges
        })
    }
}
