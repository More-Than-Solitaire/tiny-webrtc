package org.webrtc;

import androidx.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.morethansolitaire.tinywebrtc.engine.RtcEncoding;
import org.morethansolitaire.tinywebrtc.engine.RtcLines;
import org.morethansolitaire.tinywebrtc.engine.RtcSender;
import org.webrtc.RtpParameters.DegradationPreference;
import org.webrtc.RtpParameters.Encoding;

/** Turns Google's {@link RtpParameters} into the web's */
final class SenderParameters {
  /** What the web calls each {@link Priority} */
  private static final String[] PRIORITIES = {"very-low", "low", "medium", "high"};

  /** Not for objects */
  private SenderParameters() {}

  /** The encoding that every sender has if the app says nothing */
  static List<Encoding> one() {
    return new ArrayList<>(Collections.singletonList(new Encoding("", true, null)));
  }

  /** A copy of {@code all}, as the app can change those it has */
  static List<Encoding> copy(List<Encoding> all) {
    List<Encoding> copies = new ArrayList<>();
    for (Encoding it : all) {
      // the only encoding of a sender has an empty one, as with Google's library
      Encoding copy = new Encoding(it.rid == null ? "" : it.rid, it.active, it.scaleResolutionDownBy);
      copy.bitratePriority = it.bitratePriority;
      copy.networkPriority = it.networkPriority;
      copy.maxBitrateBps = it.maxBitrateBps;
      copy.minBitrateBps = it.minBitrateBps;
      copy.maxFramerate = it.maxFramerate;
      copy.numTemporalLayers = it.numTemporalLayers;
      copy.ssrc = it.ssrc;
      copy.adaptiveAudioPacketTime = it.adaptiveAudioPacketTime;
      copy.scalabilityMode = it.scalabilityMode;
      copies.add(copy);
    }
    return copies;
  }

  /** Those of {@code sender} */
  static RtpParameters of(RtcSender sender) {
    return new RtpParameters("", preference(sender.getPreference()), new RtpParameters.Rtcp("", true), Collections.emptyList(), encodings(sender), new ArrayList<>());
  }

  /** How {@code sender} sends its track, in objects that nobody else has */
  private static List<Encoding> encodings(RtcSender sender) {
    List<Encoding> all = new ArrayList<>();
    for (RtcEncoding it : sender.getEncodings()) all.add((Encoding) it.origin);
    return all.isEmpty() ? one() : copy(all);
  }

  /** Has {@code sender}, which is one of {@code lines}, send its track as {@code wanted} say; false if they have other encodings than it, or the line is over */
  static boolean set(RtcLines lines, RtcSender sender, RtpParameters wanted) {
    if (!fit(encodings(sender), wanted.encodings)) return false;
    DegradationPreference it = wanted.degradationPreference;
    // the older name for the same, which Google's library doesn't keep either
    if (it == DegradationPreference.DISABLED) it = DegradationPreference.MAINTAIN_FRAMERATE_AND_RESOLUTION;
    return lines.setParameters(sender, of(wanted.encodings), it == null ? null : it.name().toLowerCase(Locale.ROOT).replace('_', '-'));
  }

  /** What Google calls {@code web}, or null for null */
  @Nullable
  private static DegradationPreference preference(@Nullable String web) {
    return web == null ? null : DegradationPreference.valueOf(web.replace('-', '_').toUpperCase(Locale.ROOT));
  }

  /** Whether {@code wanted} are the same encodings as {@code there}, as WebRTC doesn't take more, fewer or others */
  private static boolean fit(List<Encoding> there, List<Encoding> wanted) {
    if (there.size() != wanted.size()) return false;
    for (int i = 0; i < there.size(); i++) {
      Encoding it = wanted.get(i);
      if (!there.get(i).rid.equals(it.rid == null ? "" : it.rid) || it.bitratePriority <= 0 || (it.scaleResolutionDownBy != null && it.scaleResolutionDownBy < 1)) return false;
      if (it.maxBitrateBps != null && it.minBitrateBps != null && it.maxBitrateBps < it.minBitrateBps) return false;
    }
    return true;
  }

  /** {@code all} in the web's words, each with a copy of what it was; what a web view can't do is in the log */
  static List<RtcEncoding> of(List<Encoding> all) {
    List<RtcEncoding> those = new ArrayList<>();
    for (Encoding it : copy(all)) {
      if (it.minBitrateBps != null) Unavailable.ignore("RtpParameters.Encoding.minBitrateBps", "the web view sends less if the network can't take more");
      if (it.numTemporalLayers != null) Unavailable.ignore("RtpParameters.Encoding.numTemporalLayers", "the web view chooses them");
      String priority = it.networkPriority == Priority.LOW ? null : PRIORITIES[it.networkPriority];
      those.add(new RtcEncoding(it.rid, it.active, it.scaleResolutionDownBy, it.maxBitrateBps, it.maxFramerate, it.scalabilityMode, priority, it));
    }
    return those;
  }
}
