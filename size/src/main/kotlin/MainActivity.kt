package org.morethansolitaire.tinywebrtc.size

import android.app.Activity
import android.os.Bundle
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Does what the flavor's [use] does, so that R8 keeps it, and uses coroutines as any app would */
class MainActivity : Activity() {
    /** Where [use] runs */
    private val scope = MainScope()

    /** What [use] waits for */
    private val started = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scope.launch {
            started.first { it }
            title = use(this@MainActivity)
        }
        started.value = true
    }
}
