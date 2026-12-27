package org.webrtc;

import android.os.Handler;
import android.os.HandlerThread;
import androidx.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.morethansolitaire.tinywebrtc.Device;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;

/** The cameras, what sinks hear of frames, and what renderers show, for all connections of a factory */
final class Pictures {
  /** Gives the factory's page, which opens if there's none: an app can show its camera before it connects */
  interface Pages {
    FactoryPage get();
  }

  /** What the web view can encode and decode */
  final Codecs codecs;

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

  /** The sources whose cameras are on or close just now, by the numbers that pages know them by. Others aren't in here, as whoever hears of a camera is often a whole screen. */
  private final Map<Integer, Source> sources = new ConcurrentHashMap<>();

  /** The sources whose own frames a page draws, by the numbers that pages know them by */
  private final Map<Integer, Drawing> drawings = new ConcurrentHashMap<>();

  /** Where the app's own frames are turned into what a page can read, or null before the first; guarded by this */
  @Nullable private HandlerThread painter;

  /** Whether the factory is given up; guarded by this */
  private boolean ended;

  /** The tracks that have sinks which hear of frames, by the names that pages know them by */
  private final Map<String, TrackState> counted = new ConcurrentHashMap<>();

  /** The pictures of the factory whose pages {@code pages} gives, and which calls the app on {@code thread} */
  Pictures(Pages pages, WebRtcThread thread) {
    this.pages = pages;
    codecs = new Codecs(pages, thread);
  }

  /** The factory's page */
  FactoryPage page() {
    return pages.get();
  }

  /** The {@link #painter}, or null if the factory is given up */
  @Nullable
  private synchronized Handler painter() {
    if (ended) return null;
    if (painter == null) {
      painter = new HandlerThread("frames");
      painter.start();
    }
    return new Handler(painter.getLooper());
  }

  /** The factory is given up, so nothing is drawn any more */
  synchronized void end() {
    ended = true;
    if (painter != null) painter.quitSafely();
  }

  /** What a page has of a {@link VideoSource} */
  final class Source {
    /** What pages call it */
    final int number = made.incrementAndGet();

    /** The pages that know it; guarded by this */
    private final Set<FactoryPage> known = Collections.newSetFromMap(new WeakHashMap<>());

    /** See {@link #limit}, as a part of a script; guarded by this */
    private String limits = "0, 0, 0";

    /** See {@link #hint}; guarded by this */
    private boolean isScreen;

    /** The tracks of it that the app still has; guarded by itself, and never with another lock in it */
    private final Set<TrackState> tracks = Collections.newSetFromMap(new WeakHashMap<>());

    /** How often it was started, which is the number of the last start; guarded by this */
    private int start;

    /** The last start, and those before it whose cameras close just now, by their numbers; guarded by this */
    private final Map<Integer, Start> starts = new HashMap<>();

    /** Whether the app gave it up; guarded by this */
    private boolean isDropped;

    /** Whether the app's own frames are sent: not after their capturer stopped, as one that's late would show the screen again; guarded by this */
    private boolean draws = true;

    /** Has a page draw the app's own frames, or null before the first; guarded by this */
    @Nullable private Drawing drawing;

    /** Whether the app has a {@link VideoProcessor} for it, which can't have a camera's pictures; written while holding this */
    private volatile boolean isProcessed;

    /** Has a {@link VideoProcessor} be there or not; throws an {@link UnsupportedOperationException} if a camera is on */
    synchronized void process(boolean is) {
      if (is && isFilming()) throw refusal();
      isProcessed = is;
    }

    /** Throws an {@link UnsupportedOperationException} if a camera mustn't be opened, as the app wants to change its pictures first */
    void checkCamera() {
      if (isProcessed) throw refusal();
    }

    /** What to throw for a {@link VideoProcessor} with a camera: the app would send what it wanted to hide */
    private UnsupportedOperationException refusal() {
      return Unavailable.refuse("VideoProcessor for a camera of this library", "the camera's pictures stay in the web view");
    }

    /** Whether a camera is on */
    private synchronized boolean isFilming() {
      Start it = starts.get(start);
      return it != null && !it.isStopping;
    }

    /** The app's own frames come from now on, or none any more, and then the last one is gone at once */
    synchronized void draws(boolean is) {
      draws = is;
      if (!is && drawing != null) drawing.clear();
    }

    /** Whether its tracks have the app's own frames, which their sinks get at once and not from the page */
    synchronized boolean isDrawing() {
      // one that's still being made ready isn't drawn once that stopped or a camera is on
      return drawing != null && draws && !isFilming() && drawing.isDrawing();
    }

    /**
     * Sends {@code frame}, and hands it to the sinks of its tracks; throws an {@link IllegalStateException} if a camera is on, and an
     * {@link UnsupportedOperationException} for a frame without pixels
     */
    void draw(VideoFrame frame) {
      if (frame.getBuffer() instanceof PageBuffer && !((PageBuffer) frame.getBuffer()).hasPixels()) {
        throw Unavailable.refuse("frames of another track sent on", "their pixels stay in the web view; send the track itself");
      }
      Drawing it;
      synchronized (this) {
        checkNotFilming();
        if (drawing == null) {
          Handler painter = painter();
          if (painter == null) return;
          drawing = new Drawing(this, painter);
        }
        it = drawing;
      }
      List<TrackState> all = tracks();
      for (TrackState track : all) track.tellFrame(frame);
      // as with Google's library, nobody gets a frame from before there was a track
      if (all.isEmpty()) return;
      drawings.put(number, it);
      boolean isSent;
      synchronized (this) {
        // the sinks had their time with it, and another thread could have opened a camera
        checkNotFilming();
        isSent = draws;
        if (isSent) it.draw(frame);
      }
      if (!isSent) Unavailable.ignore("Frames after onCapturerStopped", "they aren't sent until onCapturerStarted(true), as a late one would show a screen again");
    }

    /** Throws an {@link IllegalStateException} if a camera is on; needs the lock */
    private void checkNotFilming() {
      if (isFilming()) throw new IllegalStateException("A camera is on for this source, which can't send the app's own frames at the same time.");
    }

    /** The factory's page, which knows this and its tracks then, or null if the factory is given up */
    @Nullable
    FactoryPage open() {
      FactoryPage page;
      try {
        page = page();
      } catch (IllegalStateException e) {
        return null;
      }
      for (TrackState it : tracks()) it.tell(page);
      in(page);
      return page;
    }

    /** {@link #tracks} as they are now */
    private List<TrackState> tracks() {
      synchronized (tracks) {
        return new ArrayList<>(tracks);
      }
    }

    /** One start of the camera */
    private final class Start {
      /** Hears of it */
      final CameraListener listener;

      /** The page that the camera is in */
      final FactoryPage page;

      /** Whether the app closed it, so that the listener has to hear when that's done; guarded by the {@link Source} */
      boolean isStopping;

      /** One in {@code page}, which {@code listener} hears of */
      Start(CameraListener listener, FactoryPage page) {
        this.listener = listener;
        this.page = page;
      }
    }

    /** Has {@code track} be one of it, until {@link #remove} */
    void add(TrackState track) {
      synchronized (tracks) {
        tracks.add(track);
      }
    }

    /** {@code track} is over */
    void remove(TrackState track) {
      synchronized (tracks) {
        tracks.remove(track);
      }
    }

    /** The start {@code number}, or null if there's another one since or it's over */
    @Nullable
    private synchronized Start get(int number) {
      return starts.get(number);
    }

    /** Lets go of the start {@code number} and whoever hears of it, unless {@code onlyIfNotStopping} and the page still has to say that it's closed; returns whether it was stopping */
    private synchronized boolean end(int number, boolean onlyIfNotStopping) {
      Start it = starts.get(number);
      if (it == null || (it.isStopping && onlyIfNotStopping)) return false;
      starts.remove(number);
      if (starts.isEmpty()) sources.remove(this.number);
      return it.isStopping;
    }

    /** The app gave it up; the pages let go of it once its camera is off and its tracks are over */
    void drop() {
      draws(false);
      drawings.remove(number);
      synchronized (this) {
        isDropped = true;
        run("dropSource(" + number + ")");
      }
    }

    /** Has {@code page} know it, before anything about it */
    synchronized void in(FactoryPage page) {
      if (!known.add(page)) return;
      page.run("newSource(" + number + "); limitSource(" + number + ", " + limits + "); hintSource(" + number + ", " + isScreen + ")");
      if (isDropped) page.run("dropSource(" + number + ")");
    }

    /** Runs {@code script} in all pages that know it */
    private void run(String script) {
      for (FactoryPage it : known) it.run(script);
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
      FactoryPage page = page();
      // if this is a new page, as the one before is gone, the app's preview is there again with the camera
      for (TrackState it : tracks()) it.tell(page);
      synchronized (this) {
        in(page);
        Start before = starts.get(start);
        // it's the same camera for the app, or one in a page that's gone
        if (before != null && !before.isStopping) starts.remove(start);
        starts.put(++start, new Start(listener, page));
        sources.put(number, this);
        // a source has either a camera or the app's own frames, which may go on once it's off
        if (drawing != null) drawing.clear();
        page.run("startCamera(" + number + ", { start: " + start + ", id: " + FactoryPage.quote(id) + ", facing: '" + (isFront ? "user" : "environment") + "', width: " + width
            + ", height: " + height + ", frameRate: " + frameRate + " })");
        return start;
      }
    }

    /** Closes the camera, which the listener hears of once it's done */
    synchronized void stop() {
      Start it = starts.get(start);
      if (it == null) return;
      it.isStopping = true;
      it.page.run("stopCamera(" + number + ", " + start + ")");
    }
  }

  /** A source without a camera */
  Source source() {
    return new Source();
  }

  /** Has the page tell {@code track} of its frames */
  void count(TrackState track, FactoryPage page) {
    counted.put(track.feed, track);
    page.run("countFrames(" + FactoryPage.quote(track.feed) + ")");
  }

  /** Has the page not count the frames of {@code track} any more */
  void stopCounting(TrackState track, FactoryPage page) {
    counted.remove(track.feed);
    page.run("stopCounting(" + FactoryPage.quote(track.feed) + ")");
  }

  /** Whether {@code type} is something that {@link #onPosted} knows */
  static boolean knows(String type) {
    return type.startsWith("camera") || type.equals("drawn") || type.equals("codecs") || type.equals("frames") || type.equals("shown") || type.equals("limitRefused");
  }

  /** Follows what the page says of {@code key}, a source or a view, or of a feed; on the factory's thread */
  void onPosted(FactoryPage from, String type, int key, String value) {
    if (type.equals("frames")) {
      String[] it = value.split(" ");
      TrackState track = counted.get(it[0]);
      if (track != null && !track.hasOwnFrames()) track.tellFrames(Integer.parseInt(it[1]), Integer.parseInt(it[2]), Integer.parseInt(it[3]));
      return;
    }
    if (type.equals("codecs")) {
      codecs.tell(value);
      return;
    }
    if (type.equals("drawn")) {
      Drawing drawing = drawings.get(key);
      if (drawing != null) drawing.drawn();
      if (!value.isEmpty()) Logging.e(TAG, "A frame couldn't be drawn: " + value);
      return;
    }
    if (type.equals("shown")) {
      String[] it = value.split(" ");
      SurfaceViewRenderer.shown(key, Integer.parseInt(it[0]), Integer.parseInt(it[1]));
      return;
    }
    if (type.equals("limitRefused")) {
      Logging.w(TAG, "The camera's pictures weren't limited: " + value);
      return;
    }
    String[] it = value.split(" ", 2);
    int number = Integer.parseInt(it[0]);
    Source source = sources.get(key);
    Source.Start start = source == null ? null : source.get(number);
    if (start == null) return;
    switch (type) {
      case "cameraOpen":
        start.listener.onOpen(number);
        break;
      case "cameraFrames":
        start.listener.onFrames(number);
        break;
      case "cameraRefused": {
        String why = from.refusal(Device.CAMERA);
        String reason = "The camera couldn't be opened: " + (why == null ? it[1] : why);
        Logging.e(TAG, reason);
        start.listener.onRefused(number, reason);
        source.end(number, true);
        break;
      }
      case "cameraLost":
        start.listener.onLost(number, "The system took the camera");
        source.end(number, true);
        break;
      case "cameraClosed":
        source.end(number, false);
        start.listener.onClosed();
        break;
      default:
        throw new IllegalStateException(type);
    }
  }

  /** {@code page} is gone because of {@code reason}, or ends, and with it every camera that was on in it; on the factory's thread */
  void gone(FactoryPage page, String reason) {
    codecs.gone(page);
    for (Drawing it : drawings.values()) it.gone(page);
    for (Source source : new ArrayList<>(sources.values())) {
      Map<Integer, Source.Start> starts;
      synchronized (source) {
        starts = new HashMap<>(source.starts);
      }
      for (Map.Entry<Integer, Source.Start> it : starts.entrySet()) {
        // the app may have opened it in the next page by now
        if (it.getValue().page != page) continue;
        it.getValue().listener.onLost(it.getKey(), reason);
        // the page can't say any more that it's closed
        if (source.end(it.getKey(), false)) it.getValue().listener.onClosed();
      }
    }
  }
}
