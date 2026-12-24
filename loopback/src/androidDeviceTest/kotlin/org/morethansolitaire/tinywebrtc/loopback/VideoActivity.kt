package org.morethansolitaire.tinywebrtc.loopback

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout

/** An app's screen, for the tests to put web views on */
class VideoActivity : Activity() {
    /** What's on it; only used on the main thread */
    lateinit var root: FrameLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root = FrameLayout(this)
        // no test picture has it
        root.setBackgroundColor(Color.GRAY)
        setContentView(root)
    }
}
