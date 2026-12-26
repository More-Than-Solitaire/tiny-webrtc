package org.webrtc;

import androidx.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;
import org.webrtc.RtpTransceiver.RtpTransceiverDirection;

/**
 * The lines of a connection, with who sends and receives in each. What the app has, such as an {@link RtpSender}, only stands for something in here. The app's
 * calls change it at once, as Google's do, and the page tells after each description what the web view made of it.
 */
final class Lines {
  /** Reads something of a line */
  interface Reading<T> {
    T of(Line line);
  }

  /** Who sends in a line */
  static final class Sender {
    /** See {@link RtpSender#id} */
    final String id;

    /** The line, which can be another one than the app was told first; guarded by the {@link Lines} */
    Line line;

    /** What's sent, or null; guarded by the {@link Lines} */
    @Nullable TrackState track;

    /** The ids of the streams that it's in for the other side; guarded by the {@link Lines} */
    List<String> streams;

    /** How it's sent, as the app wants it; guarded by the {@link Lines} */
    List<RtpParameters.Encoding> encodings = SenderParameters.one();

    /** What matters more if the network is slow, or null if the app left it open; guarded by the {@link Lines} */
    @Nullable RtpParameters.DegradationPreference preference;

    /** The tones that still wait; guarded by the {@link Lines} */
    String tones = "";

    /** How long each tone is, and how long it's quiet between two, in ms; guarded by the {@link Lines} */
    int toneMs = 100, gapMs = 50;

    /** One that sends {@code track} in {@code line} */
    private Sender(String id, Line line, @Nullable TrackState track, List<String> streams) {
      this.id = id;
      this.line = line;
      this.track = track;
      this.streams = new ArrayList<>(streams);
    }
  }

  /** A line; everything that isn't final is guarded by the {@link Lines} */
  static final class Line {
    /** What the page calls it */
    private final int key;

    /** Whether tones can be sent in it, as the page said last; guarded by the {@link Lines} */
    boolean takesTones;

    /** What arrives in it */
    final TrackState theirs;

    /** Who sends in it */
    Sender sender;

    /** See {@link RtpTransceiver#getMid} */
    @Nullable String mid;

    /** See {@link RtpTransceiver#getDirection} */
    RtpTransceiverDirection direction;

    /** See {@link RtpTransceiver#getCurrentDirection} */
    @Nullable RtpTransceiverDirection now;

    /** Whether it has ended */
    boolean stopped;

    /** Whether something was ever sent in it, as another track gets a line of its own then */
    private boolean wasUsed;

    /** The ids of the streams that the other side sends in it, or null if it sends nothing */
    @Nullable private List<String> streams;

    /** Hears of the first packet, or null */
    @Nullable private RtpReceiver.Observer observer;

    /** The line {@code key} for {@code kind}, whose track of the other side has this {@code id} */
    private Line(Lines lines, int key, String kind, String id, RtpTransceiverDirection direction) {
      this.key = key;
      this.direction = direction;
      theirs = new TrackState(kind, id, (isOn, volume) -> lines.connection.run("hear(" + key + ", " + isOn + ", " + volume + ")"),
          kind.equals(MediaStreamTrack.VIDEO_TRACK_KIND) ? lines.connection.number() + "/" + key : null, lines.pictures, lines.page);
    }
  }

  /** What the web calls each {@link RtpTransceiverDirection}, in their order */
  private static final String[] DIRECTIONS = {"sendrecv", "sendonly", "recvonly", "inactive", "stopped"};

  /** The connection */
  private final PeerConnection connection;

  /** The page it's in */
  private final FactoryPage page;

  /** What shows the videos in it */
  private final Pictures pictures;

  /** All lines, in their order; guarded by this */
  private final List<Line> all = new ArrayList<>();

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

  /** How many lines the app made; guarded by this */
  private int made;

  /** Whether the connection is closed or has failed; guarded by this */
  private boolean isOver;

  /** The lines of {@code connection}, which is in {@code page} */
  Lines(PeerConnection connection, FactoryPage page, Pictures pictures) {
    this.connection = connection;
    this.page = page;
    this.pictures = pictures;
  }

  /** {@code texts} as a list in a script */
  private static String quote(List<String> texts) {
    StringBuilder script = new StringBuilder("[");
    for (String it : texts) script.append(FactoryPage.quote(it)).append(", ");
    return script.append("]").toString();
  }

  /** Sends {@code track} in a line that's free or in a new one */
  synchronized RtpSender addTrack(TrackState track, List<String> streamIds) {
    for (Line it : all) if (it.sender.track == track) throw new IllegalStateException("C++ addTrack failed.");
    checkAdding(track);
    Line line = null;
    for (Line it : all) {
      if (it.sender.track != null || it.stopped || it.wasUsed || !it.theirs.kind.equals(track.kind)) continue;
      line = it;
      break;
    }
    if (line == null) {
      line = make(track.kind, RtpTransceiverDirection.SEND_RECV);
      line.sender = new Sender(senderId(track), line, track, streamIds);
    } else {
      line.sender.track = track;
      line.sender.streams = new ArrayList<>(streamIds);
      line.direction = direction(true, receives(line.direction));
    }
    connection.run("addTrack(" + line.key + ", " + track.number + ", " + FactoryPage.quote(line.sender.id) + ", " + quote(streamIds) + ")");
    RtpSender sender = new RtpSender(this, line.sender);
    senders.add(sender);
    return sender;
  }

  /** The id of a new sender: that of its {@code track}, unless there's none or another sender has it, as an offer with the same one twice is refused */
  private String senderId(@Nullable TrackState track) {
    boolean isFree = track != null;
    for (Line it : all) if (isFree && it.sender != null && it.sender.id.equals(track.id)) isFree = false;
    return isFree ? track.id : UUID.randomUUID().toString();
  }

  /** Makes a new line for {@code kind}, for {@code track} or one that comes later if it's null */
  synchronized RtpTransceiver addTransceiver(String kind, @Nullable TrackState track, RtpTransceiver.RtpTransceiverInit init) {
    if (init.direction == RtpTransceiverDirection.STOPPED) throw new IllegalStateException("C++ addTransceiver failed.");
    checkAdding(track);
    Line line = make(kind, init.direction);
    line.sender = new Sender(senderId(track), line, track, init.streamIds);
    if (!init.sendEncodings.isEmpty()) line.sender.encodings = SenderParameters.copy(init.sendEncodings);
    connection.run("addTransceiver(" + line.key + ", '" + kind + "', " + (track == null ? "null" : track.number) + ", " + FactoryPage.quote(line.sender.id) + ", "
        + quote(init.streamIds) + ", '" + DIRECTIONS[init.direction.ordinal()] + "', " + SenderParameters.script(init.sendEncodings) + ")");
    RtpTransceiver transceiver = new RtpTransceiver(this, line);
    transceivers.add(transceiver);
    return transceiver;
  }

  /** Throws if there can't be a line for {@code track}, and has the page know it otherwise */
  private void checkAdding(@Nullable TrackState track) {
    if (isOver) throw new IllegalStateException("The connection is closed.");
    if (track != null && !known(track)) throw new IllegalStateException("It's over, or it's a track of the other side, which a web view can't send on.");
  }

  /** Has {@code track} be held by one more sender, and the page know it; false if it's over, or not the app's own */
  private boolean known(TrackState track) {
    return track.number > 0 && track.hold(page);
  }

  /** A line that the app makes, still without a sender */
  private Line make(String kind, RtpTransceiverDirection direction) {
    Line line = new Line(this, ++made, kind, UUID.randomUUID().toString(), direction);
    all.add(line);
    return line;
  }

  /** Whether something is received in a line with this {@code direction} */
  private static boolean receives(RtpTransceiverDirection direction) {
    return direction == RtpTransceiverDirection.SEND_RECV || direction == RtpTransceiverDirection.RECV_ONLY;
  }

  /** The direction of a line in which this side {@code sends} and {@code receives}, or not */
  private static RtpTransceiverDirection direction(boolean sends, boolean receives) {
    if (sends) return receives ? RtpTransceiverDirection.SEND_RECV : RtpTransceiverDirection.SEND_ONLY;
    return receives ? RtpTransceiverDirection.RECV_ONLY : RtpTransceiverDirection.INACTIVE;
  }

  /** The direction by the web's {@code name}, or null if that's null */
  @Nullable
  private static RtpTransceiverDirection direction(@Nullable String name) {
    for (RtpTransceiverDirection it : RtpTransceiverDirection.values()) if (DIRECTIONS[it.ordinal()].equals(name)) return it;
    return null;
  }

  /** Stops sending what {@code sender} sends; false if it isn't one of this connection, or that's closed */
  synchronized boolean removeTrack(Sender sender) {
    if (isOver || !all.contains(sender.line)) return false;
    TrackState before = sender.track;
    if (before == null) return true;
    sender.track = null;
    sender.line.direction = direction(false, receives(sender.line.direction));
    connection.run("removeTrack(" + sender.line.key + ")");
    before.letGo();
    return true;
  }

  /** Has {@code sender} send {@code track} from now on, or nothing if it's null; false if it can't */
  synchronized boolean setTrack(Sender sender, @Nullable TrackState track) {
    if (isOver || sender.line.stopped) return false;
    if (track != null && (!track.kind.equals(sender.line.theirs.kind) || !known(track))) return false;
    TrackState before = sender.track;
    sender.track = track;
    connection.run("setTrack(" + sender.line.key + ", " + (track == null ? "null" : track.number) + ")");
    if (before != null) before.letGo();
    return true;
  }

  /** Has the other side see the track of {@code sender} in these streams, once there's a new offer */
  synchronized void setStreams(Sender sender, List<String> streamIds) {
    sender.streams = new ArrayList<>(streamIds);
    if (!isOver) connection.run("setStreams(" + sender.line.key + ", " + quote(streamIds) + ")");
  }

  /** See {@link #setStreams} */
  synchronized List<String> streams(Sender sender) {
    return new ArrayList<>(sender.streams);
  }

  /** What {@code sender} sends, or null */
  @Nullable
  synchronized TrackState track(Sender sender) {
    return sender.track;
  }

  /** Has the next offer or answer use {@code line} this way; false if it's over */
  synchronized boolean setDirection(Line line, RtpTransceiverDirection direction) {
    if (isOver || line.stopped || direction == RtpTransceiverDirection.STOPPED) return false;
    line.direction = direction;
    connection.run("setDirection(" + line.key + ", '" + DIRECTIONS[direction.ordinal()] + "')");
    return true;
  }

  /** Ends {@code line}, for this side at once if {@code now}, and otherwise with the next offer and answer */
  synchronized void stop(Line line, boolean now) {
    if (isOver || line.stopped) return;
    connection.run("stopLine(" + line.key + ")");
    if (now) end(line);
  }

  /** Takes note that {@code line} has ended */
  private static void end(Line line) {
    line.stopped = true;
    line.direction = RtpTransceiverDirection.STOPPED;
    line.now = null;
    TrackState before = line.sender.track;
    line.sender.track = null;
    if (before != null) before.letGo();
    line.theirs.end();
  }

  /** Whether {@code sender} is in a line for audio */
  synchronized boolean isForAudio(Sender sender) {
    return typeOf(sender.line) == MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO;
  }

  /** See {@link DtmfSender#canInsertDtmf} */
  synchronized boolean takesTones(Sender sender) {
    return !isOver && !sender.line.stopped && sender.line.takesTones && sender.track != null;
  }

  /** See {@link DtmfSender#insertDtmf} */
  synchronized boolean sendTones(Sender sender, String tones, int toneMs, int gapMs) {
    if (!takesTones(sender) || !tones.matches("[0-9A-Da-d#*,]*") || toneMs < 40 || toneMs > 6000 || gapMs < 30) return false;
    sender.tones = tones;
    sender.toneMs = toneMs;
    sender.gapMs = gapMs;
    connection.run("sendTones(" + sender.line.key + ", " + FactoryPage.quote(tones) + ", " + toneMs + ", " + gapMs + ")");
    return true;
  }

  /** The page says that {@code tones} still wait in the line {@code key} */
  synchronized void waits(int key, String tones) {
    Line it = line(key);
    if (it != null) it.sender.tones = tones;
  }

  /** See {@link RtpTransceiver#setCodecPreferences} */
  synchronized RtcError setCodecPreferences(Line line, List<RtpCapabilities.CodecCapability> codecs) {
    if (isOver || line.stopped) return RtcError.error("The line has ended.");
    String refusal = pictures.codecs.refusal(codecs, typeOf(line));
    if (refusal != null) return RtcError.error(refusal);
    connection.run("preferCodecs(" + line.key + ", " + Codecs.script(codecs) + ")");
    return RtcError.success();
  }

  /** How {@code sender} sends its track */
  synchronized RtpParameters getParameters(Sender sender) {
    return SenderParameters.of(sender);
  }

  /** Has {@code sender} send its track as {@code parameters} say; false if they have other encodings than it, or the connection is closed */
  synchronized boolean setParameters(Sender sender, RtpParameters parameters) {
    if (isOver || sender.line.stopped || !SenderParameters.fit(sender.encodings, parameters.encodings)) return false;
    sender.encodings = SenderParameters.copy(parameters.encodings);
    // the older name for the same, which Google's library doesn't keep either
    boolean isOlder = parameters.degradationPreference == RtpParameters.DegradationPreference.DISABLED;
    sender.preference = isOlder ? RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE_AND_RESOLUTION : parameters.degradationPreference;
    connection.run("setParameters(" + sender.line.key + ", { encodings: " + SenderParameters.script(sender.encodings) + ", degradationPreference: "
        + SenderParameters.script(sender.preference) + " }, 25)");
    return true;
  }

  /** What {@code what} reads of {@code line}, right now */
  synchronized <T> T read(Line line, Reading<T> what) {
    return what.of(line);
  }

  /** Tells {@code observer} when something arrives in {@code line}, or nobody if it's null */
  synchronized void watch(Line line, @Nullable RtpReceiver.Observer observer) {
    line.observer = observer;
    if (observer != null && !isOver) connection.run("watch(" + line.key + ")");
  }

  /** Has the page answer {@code question} with the stats of what {@code sender} sends */
  synchronized void askStats(int question, Sender sender) {
    askStats(question, sender.line, true);
  }

  /** Has the page answer {@code question} with the stats of what's received in {@code line} */
  synchronized void askStats(int question, Line line) {
    askStats(question, line, false);
  }

  /** Has the page answer {@code question} with the stats of {@code line}, of its sender or its receiver */
  private void askStats(int question, Line line, boolean isSender) {
    connection.run("tellLineStats(" + question + ", " + line.key + ", " + isSender + ")");
  }

  /** The same for whatever line {@code track} is in; false if it's in none */
  synchronized boolean askStats(int question, TrackState track) {
    for (Line it : all) {
      if (it.sender.track != track && it.theirs != track) continue;
      askStats(question, it, it.sender.track == track);
      return true;
    }
    return false;
  }

  /** New objects for all senders; those from before are given up */
  synchronized List<RtpSender> getSenders() {
    for (RtpSender it : senders) it.dispose();
    senders = new ArrayList<>();
    for (Line it : all) if (!it.stopped) senders.add(new RtpSender(this, it.sender));
    return Collections.unmodifiableList(new ArrayList<>(senders));
  }

  /** New objects for all receivers; those from before are given up */
  synchronized List<RtpReceiver> getReceivers() {
    for (RtpReceiver it : receivers) it.dispose();
    receivers = new ArrayList<>();
    for (Line it : all) if (!it.stopped) receivers.add(new RtpReceiver(this, it));
    return Collections.unmodifiableList(new ArrayList<>(receivers));
  }

  /** New objects for all lines; those from before are given up */
  synchronized List<RtpTransceiver> getTransceivers() {
    for (RtpTransceiver it : transceivers) it.dispose();
    transceivers = new ArrayList<>();
    for (Line it : all) transceivers.add(new RtpTransceiver(this, it));
    return Collections.unmodifiableList(new ArrayList<>(transceivers));
  }

  /** The line that the page calls {@code key}, or null */
  @Nullable
  private Line line(int key) {
    for (Line it : all) if (it.key == key) return it;
    return null;
  }

  /**
   * The web view put the track for the line {@code expected} into {@code actual}, as it knew better which one is free; {@code stays} is whether it has the first at all. On
   * the factory's thread.
   */
  synchronized void moved(int actual, int expected, boolean stays) {
    // from here on, scripts say the line's own key
    connection.run("settled(" + expected + ")");
    Line from = line(expected), to = line(actual);
    if (from == null || isOver) return;
    if (to == null) {
      to = new Line(this, actual, from.theirs.kind, UUID.randomUUID().toString(), from.direction);
      all.add(to);
    }
    // it has none, but if it ever had, that one would be sent for good
    if (to.sender != null && to.sender.track != null) to.sender.track.letGo();
    to.sender = from.sender;
    to.sender.line = to;
    to.direction = direction(true, receives(to.direction));
    if (!stays) {
      all.remove(from);
      return;
    }
    from.sender = new Sender(UUID.randomUUID().toString(), from, null, Collections.emptyList());
    from.direction = direction(false, receives(from.direction));
  }

  /** What changed for the app with a description */
  private static final class News {
    /** The lines in which the other side sends now, and those in which it doesn't any more */
    final List<Line> added = new ArrayList<>(), removed = new ArrayList<>();
  }

  /** Follows what the page says of all lines, in {@code json}, and tells {@code observer} what the other side sends now; on the factory's thread */
  void follow(String json, PeerConnection.Observer observer) {
    News news = new News();
    Map<Line, List<String>> now = new LinkedHashMap<>();
    synchronized (this) {
      if (isOver) return;
      try {
        read(new JSONArray(json), news, now);
      } catch (JSONException e) {
        // the page wrote it with JSON.stringify
        throw new IllegalStateException(e);
      }
    }
    tell(news, now, observer);
  }

  /** Takes over what {@code list} says of each line; {@code now} gets the streams of those in which the other side sends */
  private void read(JSONArray list, News news, Map<Line, List<String>> now) throws JSONException {
    List<Line> there = new ArrayList<>();
    for (int i = 0; i < list.length(); i++) {
      JSONObject it = list.getJSONObject(i);
      Line line = line(it.getInt("key"));
      if (line == null) {
        line = new Line(this, it.getInt("key"), it.getString("kind"), it.getString("track"), direction(it.getString("direction")));
        line.sender = new Sender(UUID.randomUUID().toString(), line, null, Collections.emptyList());
        all.add(line);
      }
      there.add(line);
      line.mid = it.isNull("mid") ? null : it.getString("mid");
      line.takesTones = it.getBoolean("tones");
      line.now = it.isNull("now") ? null : direction(it.getString("now"));
      line.wasUsed |= line.now == RtpTransceiverDirection.SEND_RECV || line.now == RtpTransceiverDirection.SEND_ONLY;
      if (it.getBoolean("stopped") && !line.stopped) end(line);
      List<String> ids = null;
      if (it.getBoolean("receives")) {
        ids = new ArrayList<>();
        JSONArray streams = it.getJSONArray("streams");
        for (int k = 0; k < streams.length(); k++) ids.add(streams.getString(k));
        now.put(line, ids);
      }
      if (ids != null && line.streams == null) news.added.add(line);
      if (ids == null && line.streams != null) news.removed.add(line);
      line.streams = ids;
    }
    // an ended line isn't in the web view's list any more; one that the app just made isn't in it yet
    for (Line it : new ArrayList<>(all)) {
      if (there.contains(it) || (it.mid == null && it.key > 0 && !it.stopped)) continue;
      if (!it.stopped) end(it);
      if (it.streams != null) news.removed.add(it);
      it.streams = null;
      all.remove(it);
    }
  }

  /** Tells {@code observer} of the {@code news}, in the order of Google's library; {@code now} has the streams of all that the other side sends */
  private void tell(News news, Map<Line, List<String>> now, PeerConnection.Observer observer) {
    List<MediaStream> added = new ArrayList<>(), removed = new ArrayList<>();
    for (Map.Entry<Line, List<String>> it : now.entrySet()) {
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
        for (Map.Entry<Line, List<String>> it : now.entrySet()) stays |= it.getKey().theirs == track.its && it.getValue().contains(stream.getId());
        if (!stays) stream.lose(track.its);
      }
      if (!stream.audioTracks.isEmpty() || !stream.videoTracks.isEmpty()) continue;
      streams.remove(stream.getId());
      removed.add(stream);
    }
    for (Line it : news.added) {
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
    for (Line it : news.removed) {
      RtpReceiver receiver = new RtpReceiver(this, it);
      observer.onRemoveTrack(receiver);
      receiver.dispose();
    }
    for (MediaStream it : removed) {
      observer.onRemoveStream(it);
      it.dispose();
    }
  }

  /** What {@code line} is for */
  static MediaStreamTrack.MediaType typeOf(Line line) {
    return line.theirs.kind.equals(MediaStreamTrack.AUDIO_TRACK_KIND) ? MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO : MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO;
  }

  /** Something arrived in the line {@code key}, for the first time or since it receives again; on the factory's thread */
  void arrives(int key, boolean isFirst) {
    RtpReceiver.Observer observer;
    Line line;
    synchronized (this) {
      line = line(key);
      observer = line == null ? null : line.observer;
    }
    if (observer == null) return;
    if (isFirst) observer.onFirstPacketReceived(typeOf(line));
    observer.onFirstPacketReceivedAfterReceptiveChange(typeOf(line));
  }

  /** The connection is closed or has failed: nothing is sent or received any more */
  synchronized void end() {
    if (isOver) return;
    isOver = true;
    for (Line it : all) {
      it.theirs.end();
      // the senders still say which one they had
      if (it.sender.track != null) it.sender.track.letGo();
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
