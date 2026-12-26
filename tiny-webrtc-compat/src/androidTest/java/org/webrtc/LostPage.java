package org.webrtc;

import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebView;
import androidx.test.platform.app.InstrumentationRegistry;
import java.lang.reflect.Field;

/** Ends a page as Android does when it takes a web view's process away, which nothing here can make it do */
final class LostPage {
  /** Not for objects */
  private LostPage() {}

  /** That Android ended the page's process, as it does to have more memory */
  static class Killed extends RenderProcessGoneDetail {
    @Override
    public boolean didCrash() {
      return false;
    }

    @Override
    public int rendererPriorityAtExit() {
      return WebView.RENDERER_PRIORITY_BOUND;
    }
  }

  /** The web view of {@code page} right now; only on the main thread */
  static WebView webView(HiddenPage page) {
    try {
      Field script = HiddenPage.class.getDeclaredField("page");
      script.setAccessible(true);
      Object its = script.get(page);
      Field web = its.getClass().getDeclaredField("web");
      web.setAccessible(true);
      return (WebView) web.get(its);
    } catch (ReflectiveOperationException e) {
      throw new AssertionError(e);
    }
  }

  /**
   * Has {@code page} be gone. Its web view is told, and not only whoever listens to the page: otherwise the page would live on with its connections, and two of them that send to
   * each other take so much of an emulator's processor that later tests get stuck.
   */
  static void lose(HiddenPage page) {
    InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
      WebView web = webView(page);
      web.getWebViewClient().onRenderProcessGone(web, new Killed());
    });
  }
}
