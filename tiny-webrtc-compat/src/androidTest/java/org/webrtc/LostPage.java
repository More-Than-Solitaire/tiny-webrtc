package org.webrtc;

import android.os.Handler;
import android.os.Looper;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebView;
import androidx.test.platform.app.InstrumentationRegistry;
import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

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
   * each other take so much of an emulator's processor that later tests get stuck. As its process does live on here, it's emptied before that: it would still have the output that
   * the pages of a process share before Chrome 92, and the next one would be silent.
   */
  static void lose(HiddenPage page) {
    CountDownLatch gone = new CountDownLatch(1);
    InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
      WebView web = webView(page);
      web.loadUrl("about:blank");
      tellOnceEmpty(web, gone);
    });
    try {
      if (!gone.await(60, TimeUnit.SECONDS)) throw new AssertionError("The page can't be emptied");
    } catch (InterruptedException e) {
      throw new AssertionError(e);
    }
  }

  /** Tells {@code web} that its process is gone as soon as nothing of the page's script is left, and counts {@code gone} down then */
  private static void tellOnceEmpty(WebView web, CountDownLatch gone) {
    if (gone.getCount() == 0) return;
    web.evaluateJavascript("typeof connections", type -> {
      if (!type.equals("\"undefined\"") || gone.getCount() == 0) return;
      web.getWebViewClient().onRenderProcessGone(web, new Killed());
      gone.countDown();
    });
    // asks again in any case, as a question can get lost between the two pages
    new Handler(Looper.getMainLooper()).postDelayed(() -> tellOnceEmpty(web, gone), 50);
  }
}
