package org.morethansolitaire.tinywebrtc.engine

import org.morethansolitaire.tinywebrtc.VideoWindow
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

internal actual fun FactoryPage.show(window: VideoWindow, script: String) = whenThere {
    dispatch_async(dispatch_get_main_queue()) { (page as VideoWindow.Opener).open(window, script) }
}
