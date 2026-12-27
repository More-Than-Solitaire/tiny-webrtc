package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CompletableDeferred
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.EncryptionConfig
import org.morethansolitaire.tinywebrtc.PageSetup
import org.morethansolitaire.tinywebrtc.PageWebRtc
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerPage
import org.morethansolitaire.tinywebrtc.ScriptPageListener
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.UnreviewedEncryption
import org.morethansolitaire.tinywebrtc.VideoConfig

/** Checks of the page [webRtc] runs, as it is in the library */
@OptIn(UnreviewedEncryption::class)
class PageTests(private val webRtc: TinyWebRtc) {
    /** The page can't load anything or go anywhere, also if it has an address for the microphone, can open pages for videos, draws the app's pictures, encrypts or gives samples */
    @Throws(Exception::class)
    suspend fun anAddressBlocksAsMuch() {
        val rules = listOf("connect-src", "frame-src", "img-src", "script-src")
        for ((setup, origin, pictures) in listOf(
            Triple(PageSetup(), "null", false),
            Triple(PageSetup(microphone = true), "https://tiny-webrtc.invalid", false),
            Triple(PageSetup(plays = true, opens = true), "null", false),
            Triple(PageSetup(plays = true, opens = true), "null", true),
            Triple(PageSetup(plays = true, opens = true, encrypts = true), "https://tiny-webrtc.invalid", true),
            Triple(PageSetup(plays = true, listens = true), "https://tiny-webrtc.invalid", false),
        )) {
            val tried = tryToLoad(setup, pictures)
            check(tried == listOf(origin) + rules) { "At $origin, the page was kept from $tried, and not from $rules" }
        }
    }

    /** The origin of the page with [setup], which may draw [pictures] or not, and the rules that kept it from loading something in every way there is, once it also tried to leave */
    private suspend fun tryToLoad(setup: PageSetup, pictures: Boolean): List<String> {
        val posted = CompletableDeferred<String>()
        val page = (webRtc as PageWebRtc).newPage()
        try {
            val listener =
                object : ScriptPageListener {
                    override fun onPosted(text: String) {
                        posted.complete(PeerPage.decode(text).value)
                    }

                    override fun onGone(reason: String) {
                        posted.completeExceptionally(IllegalStateException(reason))
                    }
                }
            val video = VideoConfig(pictures = pictures).takeIf { setup.opens }
            val audio = AudioConfig(samples = true).takeIf { setup.listens }
            val config = PeerConfig(audio = audio, video = video, encryption = if (setup.encrypts) EncryptionConfig() else null)
            page.load(PeerPage.html(config, ATTEMPTS), setup, listener)
            return within("the page") { posted.await() }.split('\n')
        } finally {
            page.close(afterMs = 0)
        }
    }

    private companion object {
        /** Tries to load an address by every way a page has, then to go there, and says what kept it from that if it's still there */
        val ATTEMPTS =
            """
            const url = 'https://example.com/', broken = new Set();
            document.addEventListener('securitypolicyviolation', (e) => {
              // Chrome 69 has only the short name of the one for scripts
              broken.add((e.effectiveDirective || e.violatedDirective).replace('-elem', ''));
            });
            fetch(url, { mode: 'no-cors' }).catch(() => {});
            ['img', 'script', 'iframe'].forEach((name) => {
              const element = document.createElement(name);
              element.src = url;
              document.head.appendChild(element);
            });
            later(500).then(() => { location.href = url; return later(1500); })
              .then(() => post('tried', [self.origin].concat(Array.from(broken).sort()).join('\n')));
            """.trimIndent()
    }
}
