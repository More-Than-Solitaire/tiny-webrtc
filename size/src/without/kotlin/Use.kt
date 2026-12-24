package org.morethansolitaire.tinywebrtc.size

import android.app.Activity

/** Uses nothing of the library */
suspend fun use(activity: Activity): String = activity.packageName
