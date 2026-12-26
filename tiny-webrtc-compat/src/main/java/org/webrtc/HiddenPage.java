package org.webrtc;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.morethansolitaire.tinywebrtc.Device;
import org.morethansolitaire.tinywebrtc.PageSetup;
import org.morethansolitaire.tinywebrtc.PeerPage;
import org.morethansolitaire.tinywebrtc.ScriptPage;
import org.morethansolitaire.tinywebrtc.ScriptPageListener;
import org.morethansolitaire.tinywebrtc.VideoWindow;
import org.morethansolitaire.tinywebrtc.WebViewScriptPageKt;

/** The web page nobody sees that has the connections of a factory. Any thread may call it. */
final class HiddenPage implements ScriptPageListener {
  /** A connection in the page; called on the factory's thread */
  interface Listener {
    /** The page posted {@code value} of the kind {@code type}, about the channel, step or question {@code key}, or 0 if it's about none */
    void onPosted(String type, int key, String value);

    /** The page ended because of {@code reason}, and with it the connection; nothing comes from it any more */
    void onGone(String reason);
  }

  /** What the page posts once it runs scripts */
  private static final String READY = "ready";

  /** The page's thread for the listeners */
  private final WebRtcThread thread;

  /** The page itself */
  private final ScriptPage page;

  /** What waits for the page to be there, or null once it is; guarded by this */
  private List<Runnable> waiting = new ArrayList<>();

  /** The connections in the page, by their numbers; guarded by this */
  private final Map<Integer, Listener> listeners = new TreeMap<>();

  /** How many connections there were; guarded by this */
  private int made;

  /** Whether the page goes once its last connection does; guarded by this */
  private boolean ending;

  /** Why the page is gone, or null if it isn't; guarded by this */
  private String gone;

  /** Hears what the page posts of the microphone */
  private final Sound sound;

  /** Hears what the page posts of cameras and what's seen */
  private final Pictures pictures;

  /** The main thread, where pages open others */
  private final Handler main = new Handler(Looper.getMainLooper());

  /** Opens the page; {@code thread} is where the listeners are called, and {@code sound} and {@code pictures} hear of what no connection does */
  HiddenPage(Context context, WebRtcThread thread, Sound sound, Pictures pictures) {
    this.thread = thread;
    this.sound = sound;
    this.pictures = pictures;
    page = WebViewScriptPageKt.newScriptPage(context);
    // the microphone and the camera are only opened once the app wants them, and only if it may
    page.load(html(), new PageSetup(true, true, true, true, false), this);
  }

  /** The page: it can load nothing but the app's own pictures, which are part of the script that has them, and the only scripts are this library's own */
  private static String html() {
    return "<!doctype html>\n<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; script-src 'unsafe-inline'; img-src data:\">\n"
        + "<script>\nconst bridge = " + PeerPage.BRIDGE_NAME + ";\n" + PageScripts.PAGE + "\n" + PageScripts.SOUND + "\n" + PageScripts.VIDEO + "\nfunction make(number) {\n"
        + org.morethansolitaire.tinywebrtc.PageScripts.CHANNELS + "\n" + PageScripts.MEDIA + "\n" + PageScripts.CONNECTION + "\n}\nbridge.post('" + READY + "');\n</script>";
  }

  /** {@code text} as a part of a script that can't be anything but a text */
  static String quote(String text) {
    return PeerPage.INSTANCE.quote(text);
  }

  /** Why the app can't let the page have the microphone, or null if it can */
  String refusesMicrophone() {
    return page.refusal(Device.MICROPHONE);
  }

  /** Why the app can't let the page have the camera, or null if it can */
  String refusesCamera() {
    return page.refusal(Device.CAMERA);
  }

  /** Has the page open another one in {@code window}, with {@code script}, after everything before it */
  synchronized void show(VideoWindow window, String script) {
    if (gone != null) return;
    Runnable it = () -> main.post(() -> ((VideoWindow.Opener) page).open(window, script));
    if (waiting != null) waiting.add(it); else it.run();
  }

  /** Whether the page is still there */
  synchronized boolean isAlive() {
    return gone == null;
  }

  /** Adds a connection, and returns the number the page knows it by, or 0 if the page is gone */
  synchronized int add(Listener listener) {
    if (gone != null) return 0;
    int number = ++made;
    listeners.put(number, listener);
    return number;
  }

  /** Lets go of the connection {@code number}, which has ended in the page */
  void remove(int number) {
    run("forget(" + number + ")");
    boolean last;
    synchronized (this) {
      listeners.remove(number);
      last = ending && listeners.isEmpty();
    }
    if (last) end();
  }

  /** Runs {@code script} after those before it, once the page is there */
  synchronized void run(String script) {
    if (gone != null) return;
    if (waiting != null) waiting.add(() -> page.run(script)); else page.run(script);
  }

  /** Ends the page and the thread once the last connection is gone */
  void endAfterLast() {
    boolean last;
    synchronized (this) {
      ending = true;
      last = listeners.isEmpty();
    }
    if (last) end();
  }

  /** Ends the page and the thread */
  private void end() {
    page.close(0);
    // after all that the page said, in case it couldn't say that the microphone is closed
    thread.post(() -> {
      sound.stopped(this);
      pictures.gone(this, "The factory was disposed");
    });
    thread.end();
  }

  @Override
  public void onPosted(String text) {
    if (text.equals(READY)) {
      synchronized (this) {
        for (Runnable it : waiting) it.run();
        waiting = null;
      }
      return;
    }
    thread.post(() -> {
      int line = text.indexOf('\n');
      // the connection's number, or 0 for the microphone, cameras and views, what happened, and what it's about
      String[] head = text.substring(0, line).split(" ");
      if (head[0].equals("0")) {
        String value = text.substring(line + 1);
        if (Pictures.knows(head[1])) pictures.onPosted(this, head[1], Integer.parseInt(head[2]), value); else sound.onPosted(this, head[1], value);
        return;
      }
      Listener listener;
      synchronized (this) {
        listener = listeners.get(Integer.parseInt(head[0]));
      }
      if (listener != null) listener.onPosted(head[1], Integer.parseInt(head[2]), text.substring(line + 1));
    });
  }

  @Override
  public void onGone(String reason) {
    thread.post(() -> {
      List<Listener> all;
      synchronized (this) {
        gone = reason;
        all = new ArrayList<>(listeners.values());
      }
      sound.gone(this, reason);
      pictures.gone(this, reason);
      for (Listener it : all) it.onGone(reason);
    });
  }
}
