@file:JvmName("Windows")

package org.morethansolitaire.tinywebrtc.engine

import android.os.Handler
import android.os.Looper
import org.morethansolitaire.tinywebrtc.VideoWindow

internal actual fun FactoryPage.show(window: VideoWindow, script: String) = whenThere {
    Handler(Looper.getMainLooper()).post { (page as VideoWindow.Opener).open(window, script) }
}
