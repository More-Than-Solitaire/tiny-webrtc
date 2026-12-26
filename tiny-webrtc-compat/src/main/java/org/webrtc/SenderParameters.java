package org.webrtc;

import androidx.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;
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
  static RtpParameters of(Lines.Sender sender) {
    return new RtpParameters("", sender.preference, new RtpParameters.Rtcp("", true), Collections.emptyList(), copy(sender.encodings), new ArrayList<>());
  }

  /** Whether {@code wanted} are the same encodings as {@code there}, as WebRTC doesn't take more, fewer or others */
  static boolean fit(List<Encoding> there, List<Encoding> wanted) {
    if (there.size() != wanted.size()) return false;
    for (int i = 0; i < there.size(); i++) {
      Encoding it = wanted.get(i);
      if (!there.get(i).rid.equals(it.rid == null ? "" : it.rid) || it.bitratePriority <= 0 || (it.scaleResolutionDownBy != null && it.scaleResolutionDownBy < 1)) return false;
      if (it.maxBitrateBps != null && it.minBitrateBps != null && it.maxBitrateBps < it.minBitrateBps) return false;
    }
    return true;
  }

  /** {@code all} as a part of a script, where null takes a limit away again */
  static String script(List<Encoding> all) {
    StringBuilder script = new StringBuilder("[");
    for (Encoding it : all) {
      if (it.minBitrateBps != null) Unavailable.ignore("RtpParameters.Encoding.minBitrateBps", "the web view sends less if the network can't take more");
      if (it.numTemporalLayers != null) Unavailable.ignore("RtpParameters.Encoding.numTemporalLayers", "the web view chooses them");
      script.append("{ active: ").append(it.active);
      if (it.rid != null && !it.rid.isEmpty()) script.append(", rid: ").append(FactoryPage.quote(it.rid));
      if (it.scaleResolutionDownBy != null) script.append(", scaleResolutionDownBy: ").append(it.scaleResolutionDownBy);
      script.append(", maxBitrate: ").append(it.maxBitrateBps).append(", maxFramerate: ").append(it.maxFramerate);
      if (it.scalabilityMode != null) script.append(", scalabilityMode: ").append(FactoryPage.quote(it.scalabilityMode));
      if (it.networkPriority != Priority.LOW) script.append(", networkPriority: '").append(PRIORITIES[it.networkPriority]).append("'");
      script.append(" }, ");
    }
    return script.append("]").toString();
  }

  /** {@code it} as a part of a script */
  static String script(@Nullable DegradationPreference it) {
    if (it == null) return "null";
    return "'" + it.name().toLowerCase(Locale.ROOT).replace('_', '-') + "'";
  }
}
