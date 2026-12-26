package org.webrtc;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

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

  /** What the app's own track asks of the microphone, as a part of a script; null if it's the other side's */
  private final String asks;

  /** What plays the other side's track, or null if it's the app's own */
  private final Ear ear;

  /** The pages that know the app's own track; guarded by this */
  private final Set<HiddenPage> pages = Collections.newSetFromMap(new WeakHashMap<>());

  /** Whether the app has it turned on; written while holding this */
  private volatile boolean enabled = true;

  /** How loud the app wants it, from 0 to 1; guarded by this */
  private double volume = 1;

  /** Whether it's over; written while holding this */
  private volatile boolean ended;

  /** The app's own track {@code id}, which pages call {@code number} */
  TrackState(String kind, String id, int number, String asks) {
    this.kind = kind;
    this.id = id;
    this.number = number;
    this.asks = asks;
    this.ear = null;
  }

  /** The other side's track {@code id}, which {@code ear} plays */
  TrackState(String kind, String id, Ear ear) {
    this.kind = kind;
    this.id = id;
    this.number = 0;
    this.asks = null;
    this.ear = ear;
  }

  /** Has {@code page} know the app's own track, before a connection there sends it; false if it's over */
  synchronized boolean tell(HiddenPage page) {
    if (ended) return false;
    if (pages.add(page)) page.run("newTrack(" + number + ", " + asks + ", " + enabled + ")");
    return true;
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
    for (HiddenPage it : pages) it.run("turnTrack(" + number + ", " + isOn + ")");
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

  /** Ends it: nothing is sent of it any more, and the microphone closes if nothing else needs it */
  synchronized void end() {
    if (ended) return;
    ended = true;
    for (HiddenPage it : pages) it.run("endTrack(" + number + ")");
    pages.clear();
  }
}
