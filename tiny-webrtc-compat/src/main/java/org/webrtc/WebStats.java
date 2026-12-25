package org.webrtc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Turns the page's stats into Google's, with the same Java types, as apps cast them: a script only has one kind of number */
final class WebStats {
  /** The members that are 64-bit numbers without a sign in Google's library, and so a {@link BigInteger} */
  private static final Set<String> BIG = names("bytesSent bytesReceived packetsSent candidate-pair.packetsReceived transport.packetsReceived "
      + "candidate-pair.priority requestsReceived requestsSent responsesReceived responsesSent consentRequestsSent packetsDiscardedOnSend "
      + "bytesDiscardedOnSend packetsDiscarded fecPacketsReceived fecBytesReceived fecPacketsDiscarded headerBytesReceived headerBytesSent "
      + "retransmittedPacketsReceived retransmittedBytesReceived retransmittedPacketsSent retransmittedBytesSent jitterBufferEmittedCount "
      + "totalSamplesReceived concealedSamples silentConcealedSamples concealmentEvents insertedSamplesForDeceleration "
      + "removedSamplesForAcceleration qpSum corruptionMeasurements reportsSent remote-outbound-rtp.roundTripTimeMeasurements "
      + "synthesizedSamplesEvents totalSamplesCount");

  /** Those that are 32-bit numbers without a sign or 64-bit ones with it, and so a {@link Long} */
  private static final Set<String> LONG = names("payloadType clockRate channels messagesSent messagesReceived dataChannelsOpened "
      + "dataChannelsClosed ssrc packetsReceivedWithEct1 packetsReceivedWithCe packetsReportedAsLost packetsReportedAsLostButRecovered "
      + "inbound-rtp.packetsReceived fecSsrc rtxSsrc framesReceived frameWidth frameHeight framesDecoded keyFramesDecoded framesDropped "
      + "framesAssembledFromMultiplePackets pauseCount freezeCount firCount pliCount nackCount encodingIndex framesEncoded keyFramesEncoded "
      + "framesSent hugeFramesSent qualityLimitationResolutionChanges psnrMeasurements packetsSentWithEct1 packetsWithBleachedEct1Marking "
      + "width height frames tlsGroup selectedCandidatePairChanges");

  /** Those that are 32-bit numbers with a sign, and so an {@link Integer}; every other number is a {@link Double} */
  private static final Set<String> INTEGER = names("dataChannelIdentifier port relatedPort local-candidate.priority remote-candidate.priority "
      + "packetsLost remote-inbound-rtp.roundTripTimeMeasurements ccfbMessagesSent ccfbMessagesReceived");

  /** Not for objects */
  private WebStats() {}

  /** The names in {@code all}, some with the type of the stats before them, as others have a number of another size by that name */
  private static Set<String> names(String all) {
    return new HashSet<>(Arrays.asList(all.split(" ")));
  }

  /** The report in {@code json}, which is a list of what {@code getStats()} has in a page */
  static RTCStatsReport report(String json) {
    Map<String, RTCStats> all = new LinkedHashMap<>();
    long latest = 0;
    try {
      JSONArray list = new JSONArray(json);
      for (int i = 0; i < list.length(); i++) {
        RTCStats it = stats(list.getJSONObject(i));
        latest = Math.max(latest, (long) it.getTimestampUs());
        all.put(it.getId(), it);
      }
    } catch (JSONException e) {
      // the page wrote it with JSON.stringify
      throw new IllegalStateException(e);
    }
    return new RTCStatsReport(latest == 0 ? System.currentTimeMillis() * 1000 : latest, all);
  }

  /** One of the stats, from {@code json} */
  private static RTCStats stats(JSONObject json) throws JSONException {
    String type = json.getString("type");
    Map<String, Object> members = new LinkedHashMap<>();
    for (Iterator<String> names = json.keys(); names.hasNext(); ) {
      String name = names.next();
      if (name.equals("id") || name.equals("type") || name.equals("timestamp") || json.isNull(name)) continue;
      members.put(name, member(type, name, json.get(name)));
    }
    return new RTCStats((long) (json.getDouble("timestamp") * 1000), type, json.getString("id"), members);
  }

  /** What Google's library has for {@code value}, the member {@code name} of stats of this {@code type} */
  private static Object member(String type, String name, Object value) throws JSONException {
    if (value instanceof JSONArray) {
      JSONArray list = (JSONArray) value;
      List<String> texts = new ArrayList<>();
      for (int i = 0; i < list.length(); i++) texts.add(list.getString(i));
      return texts.toArray(new String[0]);
    }
    if (value instanceof JSONObject) {
      Map<String, Object> map = new LinkedHashMap<>();
      for (Iterator<String> keys = ((JSONObject) value).keys(); keys.hasNext(); ) {
        String key = keys.next();
        map.put(key, ((JSONObject) value).getDouble(key));
      }
      return map;
    }
    if (!(value instanceof Number)) return value;
    Number number = (Number) value;
    if (is(BIG, type, name)) return new BigDecimal(number.toString()).toBigInteger();
    if (is(LONG, type, name)) return number.longValue();
    if (is(INTEGER, type, name)) return number.intValue();
    return number.doubleValue();
  }

  /** Whether {@code names} has the member {@code name} of stats of this {@code type} */
  private static boolean is(Set<String> names, String type, String name) {
    return names.contains(name) || names.contains(type + "." + name);
  }

  /** What the old {@code getStats} gives for {@code report}: the same stats by their standard names, all as texts */
  static StatsReport[] old(RTCStatsReport report) {
    List<StatsReport> all = new ArrayList<>();
    for (RTCStats it : report.getStatsMap().values()) {
      List<StatsReport.Value> values = new ArrayList<>();
      for (Map.Entry<String, Object> member : it.getMembers().entrySet()) {
        Object value = member.getValue();
        values.add(new StatsReport.Value(member.getKey(), value instanceof Object[] ? Arrays.toString((Object[]) value) : String.valueOf(value)));
      }
      all.add(new StatsReport(it.getId(), it.getType(), it.getTimestampUs() / 1000, values.toArray(new StatsReport.Value[0])));
    }
    return all.toArray(new StatsReport[0]);
  }
}
