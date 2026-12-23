# The page's script calls this by name
-keepclassmembers class org.morethansolitaire.tinywebrtc.** {
    @android.webkit.JavascriptInterface <methods>;
}
