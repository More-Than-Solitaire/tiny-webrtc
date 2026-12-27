package org.webrtc;

import androidx.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.morethansolitaire.tinywebrtc.engine.Engine;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;
import org.morethansolitaire.tinywebrtc.engine.RtcDirection;
import org.morethansolitaire.tinywebrtc.engine.RtcLine;
import org.morethansolitaire.tinywebrtc.engine.RtcLines;
import org.morethansolitaire.tinywebrtc.engine.RtcTrack;
import org.webrtc.RtpTransceiver.RtpTransceiverDirection;

/** The lines of a connection as Google's library has them: objects that the app has to give up, and the streams that the other side's tracks are in. */
final class Lines {
  /** The lines themselves */
  final RtcLines its;

  /** What the web view can encode and decode */
  private final Codecs codecs;

  /** What the app wants to be told */
  private final PeerConnection.Observer observer;

  /** The streams of the other side, by their ids; only used on the factory's thread */
  private final Map<String, MediaStream> streams = new LinkedHashMap<>();

  /** What the observer was given, which is given up with the connection; guarded by this */
  private final List<Runnable> given = new ArrayList<>();

  /** What the app asked for last, which is given up once it asks again, as with Google's library; guarded by this */
  private List<RtpSender> senders = new ArrayList<>();

  /** See {@link #senders} */
  private List<RtpReceiver> receivers = new ArrayList<>();

  /** See {@link #senders} */
  private List<RtpTransceiver> transceivers = new ArrayList<>();

  /** The lines of the connection {@code number} in {@code page}, whose {@code observer} hears of them */
  Lines(Engine engine, FactoryPage page, int number, Codecs codecs, PeerConnection.Observer observer) {
    this.codecs = codecs;
    this.observer = observer;
    its = new RtcLines(engine, page, number, this::tell);
  }

  /** What Google calls {@code direction}, whose order is the same; null for null */
  @Nullable
  static RtpTransceiverDirection of(@Nullable RtcDirection direction) {
    return direction == null ? null : RtpTransceiverDirection.values()[direction.ordinal()];
  }

  /** The other way round */
  static RtcDirection of(RtpTransceiverDirection direction) {
    return RtcDirection.values()[direction.ordinal()];
  }

  /** What {@code line} is for */
  static MediaStreamTrack.MediaType typeOf(RtcLine line) {
    return line.isAudio() ? MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO : MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO;
  }

  /** Sends {@code track} in a line that's free or in a new one */
  synchronized RtpSender addTrack(RtcTrack track, List<String> streamIds) {
    RtpSender sender = new RtpSender(this, its.addTrack(track, new ArrayList<>(streamIds)));
    senders.add(sender);
    return sender;
  }

  /** Makes a new line for {@code kind}, for {@code track} or one that comes later if it's null */
  synchronized RtpTransceiver addTransceiver(String kind, @Nullable RtcTrack track, RtpTransceiver.RtpTransceiverInit init) {
    RtcLine line = its.add(kind, track, of(init.direction), new ArrayList<>(init.streamIds), SenderParameters.of(init.sendEncodings));
    RtpTransceiver transceiver = new RtpTransceiver(this, line);
    transceivers.add(transceiver);
    return transceiver;
  }

  /** See {@link RtpTransceiver#setCodecPreferences} */
  RtcError setCodecPreferences(RtcLine line, List<RtpCapabilities.CodecCapability> wanted) {
    String refusal = codecs.refusal(wanted, typeOf(line));
    if (refusal != null) return RtcError.error(refusal);
    return its.prefer(line, Codecs.of(wanted)) ? RtcError.success() : RtcError.error("The line has ended.");
  }

  /** New objects for all senders; those from before are given up */
  synchronized List<RtpSender> getSenders() {
    for (RtpSender it : senders) it.dispose();
    senders = new ArrayList<>();
    for (RtcLine it : its.all()) if (!it.isStopped()) senders.add(new RtpSender(this, it.getSender()));
    return Collections.unmodifiableList(new ArrayList<>(senders));
  }

  /** New objects for all receivers; those from before are given up */
  synchronized List<RtpReceiver> getReceivers() {
    for (RtpReceiver it : receivers) it.dispose();
    receivers = new ArrayList<>();
    for (RtcLine it : its.all()) if (!it.isStopped()) receivers.add(new RtpReceiver(this, it));
    return Collections.unmodifiableList(new ArrayList<>(receivers));
  }

  /** New objects for all lines; those from before are given up */
  synchronized List<RtpTransceiver> getTransceivers() {
    for (RtpTransceiver it : transceivers) it.dispose();
    transceivers = new ArrayList<>();
    for (RtcLine it : its.all()) transceivers.add(new RtpTransceiver(this, it));
    return Collections.unmodifiableList(new ArrayList<>(transceivers));
  }

  /** Tells the app what the other side sends now, in the order of Google's library: it sends in the lines {@code started}, and doesn't any more in {@code ended} */
  private void tell(List<RtcLine> started, List<RtcLine> ended) {
    Map<RtcLine, List<String>> now = new LinkedHashMap<>();
    for (RtcLine it : its.all()) if (it.getStreams() != null) now.put(it, it.getStreams());
    List<MediaStream> added = new ArrayList<>(), removed = new ArrayList<>();
    for (Map.Entry<RtcLine, List<String>> it : now.entrySet()) {
      for (String id : it.getValue()) {
        MediaStream stream = streams.get(id);
        if (stream == null) {
          stream = new MediaStream(id);
          streams.put(id, stream);
          added.add(stream);
        }
        MediaStreamTrack track = MediaStreamTrack.of(it.getKey().theirs);
        if (track instanceof AudioTrack) stream.addTrack((AudioTrack) track); else stream.addTrack((VideoTrack) track);
      }
    }
    // a line can go on in another stream, and one that sends nothing is in none
    for (MediaStream stream : new ArrayList<>(streams.values())) {
      List<MediaStreamTrack> tracks = new ArrayList<>(stream.audioTracks);
      tracks.addAll(stream.videoTracks);
      for (MediaStreamTrack track : tracks) {
        boolean stays = false;
        for (Map.Entry<RtcLine, List<String>> it : now.entrySet()) stays |= it.getKey().theirs == track.its && it.getValue().contains(stream.getId());
        if (!stays) stream.lose(track.its);
      }
      if (!stream.audioTracks.isEmpty() || !stream.videoTracks.isEmpty()) continue;
      streams.remove(stream.getId());
      removed.add(stream);
    }
    for (RtcLine it : started) {
      List<MediaStream> its = new ArrayList<>();
      for (String id : now.get(it)) its.add(streams.get(id));
      RtpTransceiver transceiver = new RtpTransceiver(this, it);
      RtpReceiver receiver = new RtpReceiver(this, it);
      synchronized (this) {
        given.add(transceiver::dispose);
        given.add(receiver::dispose);
      }
      observer.onTrack(transceiver);
      observer.onAddTrack(receiver, its.toArray(new MediaStream[0]));
    }
    for (MediaStream it : added) observer.onAddStream(it);
    for (RtcLine it : ended) {
      RtpReceiver receiver = new RtpReceiver(this, it);
      observer.onRemoveTrack(receiver);
      receiver.dispose();
    }
    for (MediaStream it : removed) {
      observer.onRemoveStream(it);
      it.dispose();
    }
  }

  /** Gives up everything the app was given; on the factory's thread */
  void dispose() {
    List<Runnable> last;
    synchronized (this) {
      last = new ArrayList<>(given);
      given.clear();
      for (RtpSender it : senders) last.add(it::dispose);
      for (RtpReceiver it : receivers) last.add(it::dispose);
      for (RtpTransceiver it : transceivers) last.add(it::dispose);
    }
    for (Runnable it : last) it.run();
    for (MediaStream it : streams.values()) it.dispose();
    streams.clear();
  }
}
