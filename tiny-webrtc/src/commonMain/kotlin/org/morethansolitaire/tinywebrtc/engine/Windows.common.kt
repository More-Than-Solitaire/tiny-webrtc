package org.morethansolitaire.tinywebrtc.engine

import org.morethansolitaire.tinywebrtc.VideoWindow

/** Has this page open another one in [window], with [script], after everything before it; any thread may call it */
internal expect fun FactoryPage.show(window: VideoWindow, script: String)
