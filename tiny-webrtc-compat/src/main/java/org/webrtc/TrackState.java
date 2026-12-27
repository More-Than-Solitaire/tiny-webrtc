package org.webrtc;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;

/** A track, whichever {@link MediaStreamTrack}s the app has for it */
final class TrackState {
  /** Turns a track of the other side on or off and makes it as loud as {@code volume}, from 0 to 1 */
  interface Ear {
    void hear(boolean isOn, double volume);
  }

  /** {@link MediaStreamTrack#AUDIO_TRACK_KIND} or {@link MediaStreamTrack#VIDEO_TRACK_KIND} */
  final String kind;

  /** See {@link MediaStreamTrack#id} */
  final String id;

  /** What pages call it if it's the app's own, or 0 if it's the other side's */
  final int number;

  /** What pages call what there is to see of it; null for sound */
  final String feed;

  /** What the app's own track asks of the microphone, as a part of a script; null if it's of a camera or the other side's */
  private final String asks;

  /** Where the pictures of the app's own track come from; null if it's sound or the other side's */
  private final Pictures.Source source;

  /** What counts frames and opens views; null for sound */
  private final Pictures pictures;

  /** The page that has the other side's track, or null if it's the app's own, which every page can have */
  private final FactoryPage home;

  /** Who hears of each frame */
  private final List<VideoSink> sinks = new CopyOnWriteArrayList<>();

  /** Who shows it, without hearing of its frames */
  private final List<SurfaceViewRenderer> renderers = new CopyOnWriteArrayList<>();

  /** What plays the other side's track, or null if it's the app's own */
  private final Ear ear;

  /** The pages that know the app's own track; guarded by this */
  private final Set<FactoryPage> pages = Collections.newSetFromMap(new WeakHashMap<>());

  /** Whether the app has it turned on; written while holding this */
  private volatile boolean enabled = true;

  /** How loud the app wants it, from 0 to 1; guarded by this */
  private double volume = 1;

  /** How many senders have it; guarded by this */
  private int senders;

  /** Whether the app disposed the object that it made; guarded by this */
  private boolean released;

  /** Whether it's over; written while holding this */
  private volatile boolean ended;

  /** The app's own track {@code id} of the microphone, which pages call {@code number} */
  TrackState(String id, int number, String asks) {
    this.kind = MediaStreamTrack.AUDIO_TRACK_KIND;
    this.id = id;
    this.number = number;
    this.asks = asks;
    this.ear = null;
    feed = null;
    source = null;
    pictures = null;
    home = null;
  }

  /** The app's own track {@code id} of {@code source}, which pages call {@code number} */
  TrackState(String id, int number, Pictures.Source source, Pictures pictures) {
    this.kind = MediaStreamTrack.VIDEO_TRACK_KIND;
    this.id = id;
    this.number = number;
    this.source = source;
    this.pictures = pictures;
    asks = null;
    ear = null;
    feed = "0/" + number;
    home = null;
    source.add(this);
  }

  /** The other side's track {@code id}, which {@code ear} plays if it's sound; {@code home}, the page it's in, calls its pictures {@code feed} */
  TrackState(String kind, String id, Ear ear, String feed, Pictures pictures, FactoryPage home) {
    this.kind = kind;
    this.id = id;
    this.number = 0;
    this.asks = null;
    this.ear = ear;
    this.feed = feed;
    this.pictures = pictures;
    this.home = home;
    source = null;
  }

  /** The page that has it, or gets it now */
  FactoryPage page() {
    if (home != null) return home;
    FactoryPage page = pictures.page();
    tell(page);
    return page;
  }

  /** Has {@code sink} show it if it's a renderer, and hear of each frame otherwise */
  synchronized void addSink(VideoSink sink) {
    // nothing comes any more, and nobody would let go of the sink
    if (ended) return;
    if (sink instanceof SurfaceViewRenderer) {
      SurfaceViewRenderer renderer = (SurfaceViewRenderer) sink;
      renderer.show(this, page(), true);
      renderers.add(renderer);
      return;
    }
    boolean isFirst = sinks.isEmpty();
    sinks.add(sink);
    if (isFirst) pictures.count(this, page());
  }

  /** Has {@code sink} hear and show nothing more */
  synchronized void removeSink(VideoSink sink) {
    if (sink instanceof SurfaceViewRenderer) {
      renderers.remove(sink);
      ((SurfaceViewRenderer) sink).leave(this);
      return;
    }
    if (sinks.remove(sink) && sinks.isEmpty()) stopCounting();
  }

  /** Has no page tell of its frames any more, only where it is, as this mustn't open one */
  private void stopCounting() {
    if (home != null) pictures.stopCounting(this, home);
    for (FactoryPage it : pages) pictures.stopCounting(this, it);
  }

  /** There were {@code count} more frames of this size; on the factory's thread */
  void tellFrames(int count, int width, int height) {
    for (int i = 0; i < count; i++) {
      VideoFrame frame = new VideoFrame(new PageBuffer(this, width, height), 0, System.nanoTime());
      for (VideoSink it : sinks) it.onFrame(frame);
      frame.release();
    }
  }

  /** Whether its frames are the app's own, which {@link #tellFrame} tells of */
  boolean hasOwnFrames() {
    return source != null && source.isDrawing();
  }

  /** The app has a {@code frame} of its own for it, which its sinks get with its pixels, on the app's thread; a black one while it's turned off, as with Google's library */
  void tellFrame(VideoFrame frame) {
    if (sinks.isEmpty()) return;
    VideoFrame.Buffer pixels = frame.getBuffer();
    if (enabled) pixels.retain(); else pixels = JavaI420Buffer.black(pixels.getWidth(), pixels.getHeight());
    VideoFrame it = new VideoFrame(new PageBuffer(this, pixels), frame.getRotation(), frame.getTimestampNs());
    for (VideoSink sink : sinks) sink.onFrame(it);
    it.release();
  }

  /** Has {@code page} know the app's own track, before a connection there sends it; false if it's over */
  synchronized boolean tell(FactoryPage page) {
    if (ended) return false;
    if (!pages.add(page)) return true;
    if (source == null) {
      page.run("newTrack(" + number + ", " + asks + ", " + enabled + ")");
    } else {
      source.in(page);
      page.run("newVideo(" + number + ", " + source.number + ", " + enabled + ")");
    }
    if (!sinks.isEmpty()) pictures.count(this, page);
    for (SurfaceViewRenderer it : renderers) it.show(this, page, true);
    return true;
  }

  /** One more sender has it, which tells {@code page} of it; false if it's over. Each needs a {@link #letGo}. */
  synchronized boolean hold(FactoryPage page) {
    if (!tell(page)) return false;
    senders++;
    return true;
  }

  /** One of its senders hasn't got it any more; if that was the last one and the app gave it up before, it's over */
  synchronized void letGo() {
    if (--senders == 0 && released) end();
  }

  /** The app gives it up. As with Google's library, its senders go on with it, and it's only over once none has it. */
  synchronized void release() {
    released = true;
    if (senders == 0) end();
  }

  /** Whether the app has it turned on */
  boolean isEnabled() {
    return enabled;
  }

  /** Turns it on or off; false if it was that already */
  synchronized boolean enable(boolean isOn) {
    boolean changes = enabled != isOn;
    enabled = isOn;
    if (ended) return changes;
    if (ear != null) ear.hear(isOn, volume);
    // also if it was on, as the app may have got the permission for the microphone meanwhile
    for (FactoryPage it : pages) it.run("turnTrack(" + number + ", " + isOn + ")");
    return changes;
  }

  /** Makes it as loud as {@code level}, from 0 to 1; does nothing to the app's own, as with Google's library */
  synchronized void setVolume(double level) {
    volume = level;
    if (ear != null && !ended) ear.hear(enabled, level);
  }

  /** Whether it's over */
  boolean isEnded() {
    return ended;
  }

  /** Ends it: nothing is sent of it any more, and the microphone closes if nothing else needs it; a camera is the capturer's */
  synchronized void end() {
    if (ended) return;
    ended = true;
    // sinks and renderers are often a whole screen
    if (!sinks.isEmpty()) stopCounting();
    sinks.clear();
    renderers.clear();
    if (source != null) source.remove(this);
    for (FactoryPage it : pages) it.run("endTrack(" + number + ")");
    pages.clear();
  }
}
