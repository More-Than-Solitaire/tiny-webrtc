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
import java.util.List;
import java.util.Locale;

/** The microphone, with what the app wants done to its sound */
public class AudioSource extends MediaSource {
  /** What tracks of this ask of the microphone, as the web's {@code MediaTrackConstraints} in a script */
  final String asks;

  /** Throws an {@link UnsupportedOperationException} */
  public AudioSource(long nativeSource) {
    super(nativeSource);
    asks = null;
  }

  /** The microphone with {@code constraints}, of which those for echo, noise and gain count; all three are on unless they say otherwise */
  AudioSource(MediaConstraints constraints) {
    boolean echo = true, noise = true, gain = true;
    List<MediaConstraints.KeyValuePair> all = new ArrayList<>(constraints.optional);
    all.addAll(constraints.mandatory);
    for (MediaConstraints.KeyValuePair it : all) {
      boolean isOn = !it.getValue().equalsIgnoreCase("false");
      // Google's library has had some with a 2 at the end or without the goog
      switch (it.getKey().toLowerCase(Locale.ROOT)) {
        case "googechocancellation":
        case "googechocancellation2":
        case "echocancellation":
          echo = isOn;
          break;
        case "goognoisesuppression":
        case "goognoisesuppression2":
          noise = isOn;
          break;
        case "googautogaincontrol":
        case "googautogaincontrol2":
          gain = isOn;
          break;
        default:
          Unavailable.ignore("MediaConstraints for an AudioSource, except echo cancellation, noise suppression and gain control", "the web view has its own");
      }
    }
    asks = "{ echoCancellation: " + echo + ", noiseSuppression: " + noise + ", autoGainControl: " + gain + " }";
  }
}
