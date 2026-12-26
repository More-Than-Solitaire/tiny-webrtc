package org.webrtc;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** The cameras, what sinks hear of frames, and what renderers show, for all connections of a factory */
final class Pictures {
  /** Gives the factory's page, which opens if there's none: an app can show its camera before it connects */
  interface Pages {
    HiddenPage get();
  }

  /** What an app hears of its camera, with the number that {@link Source#start} returned; called on the factory's thread */
  interface CameraListener {
    /** The camera is open */
    void onOpen(int start);

    /** Its first picture is there */
    void onFrames(int start);

    /** It couldn't be opened because of {@code reason}; it's off then */
    void onRefused(int start, String reason);

    /** The system took it, or the page is gone; it's off then */
    void onLost(int start, String reason);

    /** It was closed, as the app asked for */
    void onClosed();
  }

  /** What the log says for it */
  private static final String TAG = "tiny-webrtc";

  /** See {@link Pages} */
  private final Pages pages;

  /** How many sources the app made */
  private final AtomicInteger made = new AtomicInteger();

  /** The app's sources, by the numbers that pages know them by */
  private final Map<Integer, Source> sources = new ConcurrentHashMap<>();

  /** The tracks that have sinks which hear of frames, by the names that pages know them by */
  private final Map<String, TrackState> counted = new ConcurrentHashMap<>();

  /** The pictures of the factory whose pages {@code pages} gives */
  Pictures(Pages pages) {
    this.pages = pages;
  }

  /** The factory's page */
  HiddenPage page() {
    return pages.get();
  }

  /** What a page has of a {@link VideoSource} */
  final class Source {
    /** What pages call it */
    final int number = made.incrementAndGet();

    /** The pages that know it; guarded by this */
    private final Set<HiddenPage> known = Collections.newSetFromMap(new WeakHashMap<>());

    /** See {@link #limit}, as a part of a script; guarded by this */
    private String limits = "0, 0, 0";

    /** See {@link #hint}; guarded by this */
    private boolean isScreen;

    /** Hears of the camera, or null before one was on; the last capturer that opened one */
    private volatile CameraListener listener;

    /** The number of the last start, which the page says with whatever it tells of it */
    private volatile int start;

    /** The page of the last start; null before */
    private volatile HiddenPage at;

    /** Has {@code page} know it, before anything about it */
    synchronized void in(HiddenPage page) {
      if (!known.add(page)) return;
      page.run("newSource(" + number + "); limitSource(" + number + ", " + limits + "); hintSource(" + number + ", " + isScreen + ")");
    }

    /** Runs {@code script} in all pages that know it */
    private void run(String script) {
      for (HiddenPage it : known) it.run(script);
    }

    /** See {@link VideoSource#adaptOutputFormat(int, int, int)}; 0 is no limit */
    synchronized void limit(int width, int height, int frameRate) {
      limits = width + ", " + height + ", " + frameRate;
      run("limitSource(" + number + ", " + limits + ")");
    }

    /** See {@link VideoSource#setIsScreencast} */
    synchronized void hint(boolean isScreen) {
      this.isScreen = isScreen;
      run("hintSource(" + number + ", " + isScreen + ")");
    }

    /** Opens the camera with Android's {@code id}, or another one in place of the one that's on, and tells {@code listener}; returns the number that it's told with */
    int start(String id, boolean isFront, int width, int height, int frameRate, CameraListener listener) {
      // before the lock, as that takes the factory's
      HiddenPage page = page();
      synchronized (this) {
        in(page);
        this.listener = listener;
        at = page;
        page.run("startCamera(" + number + ", { start: " + ++start + ", id: " + HiddenPage.quote(id) + ", facing: '" + (isFront ? "user" : "environment") + "', width: " + width
            + ", height: " + height + ", frameRate: " + frameRate + " })");
        return start;
      }
    }

    /** Closes the camera, which the listener hears of once it's done */
    synchronized void stop() {
      run("stopCamera(" + number + ")");
    }
  }

  /** A source without a camera */
  Source source() {
    Source it = new Source();
    sources.put(it.number, it);
    return it;
  }

  /** Has the page tell {@code track} of its frames */
  void count(TrackState track, HiddenPage page) {
    counted.put(track.feed, track);
    page.run("countFrames(" + HiddenPage.quote(track.feed) + ")");
  }

  /** Has the page not count the frames of {@code track} any more */
  void stopCounting(TrackState track, HiddenPage page) {
    counted.remove(track.feed);
    page.run("stopCounting(" + HiddenPage.quote(track.feed) + ")");
  }

  /** Whether {@code type} is something that {@link #onPosted} knows */
  static boolean knows(String type) {
    return type.startsWith("camera") || type.equals("frames") || type.equals("shown") || type.equals("limitRefused");
  }

  /** Follows what the page says of {@code key}, a source or a view, or of a feed; on the factory's thread */
  void onPosted(HiddenPage from, String type, int key, String value) {
    if (type.equals("frames")) {
      String[] it = value.split(" ");
      TrackState track = counted.get(it[0]);
      if (track != null) track.tellFrames(Integer.parseInt(it[1]), Integer.parseInt(it[2]), Integer.parseInt(it[3]));
      return;
    }
    if (type.equals("shown")) {
      String[] it = value.split(" ");
      SurfaceViewRenderer.shown(key, Integer.parseInt(it[0]), Integer.parseInt(it[1]));
      return;
    }
    Source source = sources.get(key);
    CameraListener listener = source == null ? null : source.listener;
    if (type.equals("limitRefused")) {
      Logging.w(TAG, "The camera's pictures weren't limited: " + value);
      return;
    }
    if (listener == null) return;
    if (type.equals("cameraClosed")) {
      listener.onClosed();
      return;
    }
    String[] it = value.split(" ", 2);
    int start = Integer.parseInt(it[0]);
    switch (type) {
      case "cameraOpen":
        listener.onOpen(start);
        break;
      case "cameraFrames":
        listener.onFrames(start);
        break;
      case "cameraRefused": {
        String why = from.refusesCamera();
        String reason = "The camera couldn't be opened: " + (why == null ? it[1] : why);
        Logging.e(TAG, reason);
        listener.onRefused(start, reason);
        break;
      }
      case "cameraLost":
        listener.onLost(start, "The system took the camera");
        break;
      default:
        throw new IllegalStateException(type);
    }
  }

  /** {@code page} is gone because of {@code reason}, or ends, and with it every camera that was on in it; on the factory's thread */
  void gone(HiddenPage page, String reason) {
    for (Source it : new HashMap<>(sources).values()) {
      CameraListener listener = it.listener;
      int start = it.start;
      // the app may have opened it in the next page by now
      if (listener != null && it.at == page) listener.onLost(start, reason);
    }
  }
}
