/*
 *  Copyright 2013 The WebRTC project authors. All Rights Reserved.
 *
 *  Use of this source code is governed by a BSD-style license
 *  that can be found in the LICENSE file in the root of the source
 *  tree. An additional intellectual property rights grant can be found
 *  in the file PATENTS.  All contributing project authors may
 *  be found in the AUTHORS file in the root of the source tree.
 */

package org.webrtc;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import org.morethansolitaire.tinywebrtc.engine.RtcTrack;

/** Tracks that belong together, such as those of one person */
public class MediaStream {
  /** The tracks for sound */
  public final List<AudioTrack> audioTracks = new ArrayList<>();

  /** The tracks for pictures */
  public final List<VideoTrack> videoTracks = new ArrayList<>();

  /** Those that {@link #dispose} leaves alone; see {@link #addPreservedTrack} */
  public final List<VideoTrack> preservedVideoTracks = new ArrayList<>();

  /** What {@link #getId} says */
  private final String id;

  /** Whether the app still may use this */
  private final Handle handle = new Handle("MediaStream");

  /** Throws an {@link UnsupportedOperationException}; {@link PeerConnectionFactory#createLocalMediaStream} makes one */
  public MediaStream(long nativeStream) {
    throw Unavailable.refuse("native MediaStream", "there's no native code");
  }

  /** The stream {@code id} without tracks */
  MediaStream(String id) {
    this.id = id;
  }

  /** Adds a track, which ends with {@link #dispose}; false if one with its id is in here */
  public boolean addTrack(AudioTrack track) {
    return add(audioTracks, track);
  }

  /** Adds a track, which ends with {@link #dispose}; false if one with its id is in here */
  public boolean addTrack(VideoTrack track) {
    return !has(preservedVideoTracks, track) && add(videoTracks, track);
  }

  /** Adds a track that {@link #dispose} leaves alone; false if one with its id is in here */
  public boolean addPreservedTrack(VideoTrack track) {
    return !has(videoTracks, track) && add(preservedVideoTracks, track);
  }

  /** Adds {@code track} to {@code all}, unless one with its id is there */
  private <T extends MediaStreamTrack> boolean add(List<T> all, T track) {
    handle.check();
    track.handle.check();
    return !has(all, track) && all.add(track);
  }

  /** Whether {@code all} have one with the id of {@code track} */
  private static boolean has(List<? extends MediaStreamTrack> all, MediaStreamTrack track) {
    for (MediaStreamTrack it : all) if (it.its.id.equals(track.its.id)) return true;
    return false;
  }

  /** Takes a track out; false if it isn't in here */
  public boolean removeTrack(AudioTrack track) {
    return !handle.isDisposed() && audioTracks.remove(track);
  }

  /** Takes a track out; false if it isn't in here */
  public boolean removeTrack(VideoTrack track) {
    return !handle.isDisposed() && (videoTracks.remove(track) | preservedVideoTracks.remove(track));
  }

  /** Takes out and gives up the object for the other side's track {@code its} */
  void lose(RtcTrack its) {
    lose(audioTracks, its);
    lose(videoTracks, its);
  }

  /** The same for those in {@code tracks} */
  private static void lose(List<? extends MediaStreamTrack> tracks, RtcTrack its) {
    for (Iterator<? extends MediaStreamTrack> all = tracks.iterator(); all.hasNext(); ) {
      MediaStreamTrack it = all.next();
      if (it.its != its) continue;
      it.dispose();
      all.remove();
    }
  }

  /** Gives it up with its tracks, except those of {@link #addPreservedTrack} */
  public void dispose() {
    if (!handle.dispose()) return;
    for (AudioTrack it : audioTracks) it.dispose();
    for (VideoTrack it : videoTracks) it.dispose();
    audioTracks.clear();
    videoTracks.clear();
    preservedVideoTracks.clear();
  }

  /** The id, by which apps find out whose tracks these are */
  public String getId() {
    handle.check();
    return id;
  }

  @Override
  public String toString() {
    return "[" + getId() + ":A=" + audioTracks.size() + ":V=" + videoTracks.size() + "]";
  }
}
