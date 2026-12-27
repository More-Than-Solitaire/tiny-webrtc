package org.webrtc;

import android.os.Looper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.morethansolitaire.tinywebrtc.engine.RtcCapabilities;
import org.morethansolitaire.tinywebrtc.engine.RtcCodec;
import org.morethansolitaire.tinywebrtc.engine.RtcCodecs;

/** What the web view can encode and decode, in Google's words. Google's getters have to answer at once, so whoever asks may have to wait for the page here. */
final class Codecs {
  /** For how long somebody may wait for a page, in ms, which has to start first */
  private static final long PATIENCE_MS = 10_000;

  /** What a page said */
  private final RtcCodecs its;

  /** Where the answer comes, and where the app's observers are called */
  private final WebRtcThread thread;

  /** What {@code its} knows, which it's told on {@code thread} */
  Codecs(RtcCodecs its, WebRtcThread thread) {
    this.its = its;
    this.thread = thread;
  }

  /** Asks a page, unless one was asked before; not while holding the factory's lock */
  void ask() {
    its.ask();
  }

  /** A page has answered, or the one that was asked is gone */
  synchronized void changed() {
    notifyAll();
  }

  /** Waits until a page has answered, or the last one that was asked had its time */
  private void await() {
    while (!its.isKnown()) {
      its.ask();
      synchronized (this) {
        long end = System.nanoTime() + PATIENCE_MS * 1_000_000;
        while (!its.isKnown() && its.isAsked()) {
          long left = (end - System.nanoTime()) / 1_000_000;
          if (left <= 0) return;
          try {
            wait(left);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
          }
        }
      }
    }
  }

  /**
   * What can be sent, or received, of {@code kind}. If the page hasn't said it yet, it's what all web views have on the main thread and on the one that calls the app's observers:
   * the answer can't come while they wait.
   */
  RtpCapabilities get(boolean sends, MediaStreamTrack.MediaType kind) {
    if (thread.isCurrent() || Looper.myLooper() == Looper.getMainLooper()) ask(); else await();
    RtcCapabilities all = its.of(sends, kind == MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO);
    if (all == null) {
      Unavailable.ignore("Codecs other than VP8, VP9 and Opus", "the web view hasn't said yet which it has, and neither the main thread nor an observer can wait for it");
      return new RtpCapabilities(basic(kind), Collections.emptyList());
    }
    List<RtpCapabilities.CodecCapability> codecs = new ArrayList<>();
    for (RtcCodec it : all.codecs) codecs.add(read(it, kind));
    List<RtpCapabilities.HeaderExtensionCapability> extensions = new ArrayList<>();
    // the web doesn't say its numbers
    for (String it : all.extensions) extensions.add(new RtpCapabilities.HeaderExtensionCapability(it, extensions.size() + 1, false));
    return new RtpCapabilities(codecs, extensions);
  }

  /** Why a line of {@code kind} can't prefer {@code codecs}, or null if it can as far as is known */
  String refusal(List<RtpCapabilities.CodecCapability> codecs, MediaStreamTrack.MediaType kind) {
    for (RtpCapabilities.CodecCapability it : codecs) {
      if (it.kind != kind || it.name == null) return "Invalid codec preferences: " + it.name + " isn't for this line";
    }
    if (!its.isKnown()) return null;
    if (!its.getCanPrefer()) return "The web view chooses the codecs before Chrome 76";
    for (RtpCapabilities.CodecCapability it : codecs) {
      if (!has(get(true, kind), it) && !has(get(false, kind), it)) return "Invalid codec preferences: there's no " + it.name + " with " + it.parameters;
    }
    return null;
  }

  /** Whether {@code all} have {@code one} */
  private static boolean has(RtpCapabilities all, RtpCapabilities.CodecCapability one) {
    for (RtpCapabilities.CodecCapability it : all.codecs) if (it.name.equalsIgnoreCase(one.name) && parameters(it).equals(parameters(one))) return true;
    return false;
  }

  /** The parameters of {@code it}, none if it has null */
  private static Map<String, String> parameters(RtpCapabilities.CodecCapability it) {
    return it.parameters == null ? Collections.emptyMap() : it.parameters;
  }

  /** What every web view has for {@code kind} */
  private static List<RtpCapabilities.CodecCapability> basic(MediaStreamTrack.MediaType kind) {
    List<RtpCapabilities.CodecCapability> all = new ArrayList<>();
    if (kind == MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO) {
      all.add(new RtpCapabilities.CodecCapability(0, "opus", kind, 48_000, 2, "audio/opus", split("minptime=10;useinbandfec=1")));
    } else {
      all.add(new RtpCapabilities.CodecCapability(0, "VP8", kind, 90_000, null, "video/VP8", split("")));
      all.add(new RtpCapabilities.CodecCapability(0, "VP9", kind, 90_000, null, "video/VP9", split("profile-id=0")));
    }
    return all;
  }

  /** {@code it} as Google's library has it. Payload types are always 0, as only a description gives them. */
  private static RtpCapabilities.CodecCapability read(RtcCodec it, MediaStreamTrack.MediaType kind) {
    String type = it.mimeType;
    return new RtpCapabilities.CodecCapability(0, type.substring(type.indexOf('/') + 1), kind, it.clockRate, it.channels == 0 ? null : it.channels, type, split(it.parameters));
  }

  /** The parameters in {@code line}, such as `profile-id=0;x=1`; one without a name has an empty one, as with Google's library */
  private static Map<String, String> split(String line) {
    Map<String, String> all = new HashMap<>();
    if (line.isEmpty()) return all;
    for (String it : line.split(";")) {
      int is = it.indexOf('=');
      all.put(is < 0 ? "" : it.substring(0, is).trim(), it.substring(is + 1).trim());
    }
    return all;
  }

  /** {@code codecs} in the web's words, as a line can prefer them */
  static List<RtcCodec> of(List<RtpCapabilities.CodecCapability> codecs) {
    List<RtcCodec> all = new ArrayList<>();
    for (RtpCapabilities.CodecCapability it : codecs) {
      StringBuilder parameters = new StringBuilder();
      for (Map.Entry<String, String> one : parameters(it).entrySet()) {
        if (parameters.length() > 0) parameters.append(';');
        if (!one.getKey().isEmpty()) parameters.append(one.getKey()).append('=');
        parameters.append(one.getValue());
      }
      String kind = it.kind == MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO ? "audio/" : "video/";
      all.add(new RtcCodec(kind + it.name, it.clockRate == null ? 0 : it.clockRate, it.numChannels == null ? 0 : it.numChannels, parameters.toString()));
    }
    return all;
  }
}
