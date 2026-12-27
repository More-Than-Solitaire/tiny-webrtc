@file:JvmName("Windows")

package org.morethansolitaire.tinywebrtc.engine

import android.os.Handler
import android.os.Looper
import org.morethansolitaire.tinywebrtc.VideoWindow

/** Has this page open another one in [window], with [script], after everything before it; any thread may call it */
internal fun FactoryPage.show(window: VideoWindow, script: String) = whenThere {
    Handler(Looper.getMainLooper()).post { (page as VideoWindow.Opener).open(window, script) }
}
