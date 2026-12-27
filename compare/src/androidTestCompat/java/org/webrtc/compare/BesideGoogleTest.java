package org.webrtc.compare;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Messenger;
import android.webkit.WebSettings;
import android.webkit.WebView;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.webrtc.Encryption;
import org.webrtc.FrameCryptorFactory;
import org.webrtc.MadeUp;

/** Connects tiny-webrtc-compat in this app to Google's own library in the app of the other flavor, which has to be installed */
public class BesideGoogleTest {
  /** The app with Google's library */
  private static final String GOOGLES = "org.webrtc.compare.google";

  /** How long the slowest emulator may take for one thing, in s */
  private static final long PATIENCE_S = 60;

  /** Whether the web view is one that Android 9 or 10 came with, and that was never updated */
  private static final boolean IS_OLD = Integer.parseInt(WebSettings.getDefaultUserAgent(
      InstrumentationRegistry.getInstrumentation().getTargetContext()).replaceFirst(".*Chrome/(\\d+).*", "$1")) < 80;

  /** One side, wherever it is */
  private abstract static class Side {
    /** What happened there, but for what the other side was told */
    final BlockingQueue<String> events = new LinkedBlockingQueue<>();

    /** Where what's for the other side goes */
    Side other;

    /** What loses packets between both, or null */
    volatile Relay relay;

    /** What the relay calls this side */
    int number;

    /** Has the side do something; see {@link Peer#run} */
    abstract void run(String... order);

    /** Follows the side */
    void onEvent(String... event) {
      if (event[0].startsWith("to")) {
        event[0] = event[0].substring(2);
        if (relay != null && event[0].equals("candidate")) event[3] = relay.candidate(number, event[3]);
        if (event[event.length - 1] != null) other.run(event);
      } else {
        events.add(String.join(" ", event));
      }
    }

    /** The next event that isn't about the connection */
    String next() throws InterruptedException {
      while (true) {
        String it = events.poll(PATIENCE_S, TimeUnit.SECONDS);
        assertNotNull("Nothing came for " + PATIENCE_S + " s", it);
        if (!it.startsWith("connection")) return it;
      }
    }

    /** Waits for all {@code wanted}, in any order, and skips others */
    void waitFor(String... wanted) throws InterruptedException {
      Set<String> missing = new HashSet<>(Arrays.asList(wanted));
      long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(PATIENCE_S);
      while (!missing.isEmpty()) {
        String it = events.poll(end - System.nanoTime(), TimeUnit.NANOSECONDS);
        assertNotNull("No " + missing + " for " + PATIENCE_S + " s", it);
        missing.remove(it);
      }
    }
  }

  /** The one in this app */
  private abstract static class Ours extends Side {
    final Peer peer = new Peer(InstrumentationRegistry.getInstrumentation().getTargetContext(), this::onEvent);
  }

  private Context context;
  private ServiceConnection binding;

  /** The one with tiny-webrtc-compat */
  private Side ours;

  /** The one with Google's library */
  private Side googles;

  @Before
  public void setUp() throws Exception {
    context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    // Google's library can't make a microphone up
    MadeUp.assumeNothingReal(context.getPackageName(), GOOGLES);
    CompletableFuture<Messenger> service = new CompletableFuture<>();
    binding = new ServiceConnection() {
      @Override
      public void onServiceConnected(ComponentName name, IBinder binder) {
        service.complete(new Messenger(binder));
      }

      @Override
      public void onServiceDisconnected(ComponentName name) {}
    };
    Intent intent = new Intent().setComponent(new ComponentName(GOOGLES, PeerService.class.getName()));
    assertTrue("The app with Google's library isn't installed", context.bindService(intent, binding, Context.BIND_AUTO_CREATE));
    Messenger to = service.get(PATIENCE_S, TimeUnit.SECONDS);
    googles = new Side() {
      private final Messenger back = new Messenger(new Handler(Looper.getMainLooper(), message -> {
        onEvent(message.getData().getStringArray(PeerService.WORDS));
        return true;
      }));

      @Override
      void run(String... order) {
        PeerService.send(to, back, order);
      }
    };
    ours = new Ours() {

      {
        MadeUp.devices(peer.connection());
      }

      @Override
      void run(String... order) {
        peer.run(order);
      }
    };
    ours.other = googles;
    googles.other = ours;
    googles.number = 1;
  }

  @After
  public void tearDown() {
    ours.run("dispose");
    googles.run("dispose");
    context.unbindService(binding);
    Encryption.forget();
  }

  /** Something to be tried with each library as the one that makes the offer */
  private interface Trial {
    void run(Side offering, Side answering) throws Exception;
  }

  private static void open(Side offering, Side answering, String label) throws Exception {
    offering.run("open", label);
    offering.run("start");
    assertEquals("state " + label + " OPEN", offering.next());
    assertEquals("state " + label + " OPEN", answering.next());
  }

  /** A text with what gets lost or misread most easily */
  private static final String ODD = "é😀 \"</script>\u2028";

  private static void carriesEverything(Side offering, Side answering, String label) throws Exception {
    open(offering, answering, label);
    for (Side[] way : new Side[][] {{offering, answering}, {answering, offering}}) {
      way[0].run("text", label, "hello " + ODD + "\0");
      assertEquals("text " + label + " hello " + ODD + "\0", way[1].next());
      // the last is the most that both take; web views from before Chrome 80 have an older kind of SDP, which can't say more than 64 KB
      for (int size : IS_OLD ? new int[] {1, 1200, 65_536} : new int[] {1, 1200, 65_536, 262_144}) {
        way[0].run("bytes", label, "3", String.valueOf(size));
        for (int i = 0; i < 3; i++) assertEquals("bytes " + label + " " + Peer.sum(i, size), way[1].next());
      }
    }
    // a second channel needs no new offer
    answering.run("open", "second");
    assertEquals("state second OPEN", answering.next());
    assertEquals("state second OPEN", offering.next());
  }

  private static void losesNothingOnClosing(Side offering, Side answering) throws Exception {
    open(offering, answering, "all");
    offering.run("bytes", "all", "50", "60000");
    offering.run("text", "all", "the end");
    offering.run("close", "all");
    for (int i = 0; i < 50; i++) assertEquals("bytes all " + Peer.sum(i, 60_000), answering.next());
    assertEquals("text all the end", answering.next());
    for (Side it : new Side[] {offering, answering}) {
      assertEquals("state all CLOSING", it.next());
      assertEquals("state all CLOSED", it.next());
    }
    // the connection goes on
    offering.run("open", "next");
    assertEquals("state next OPEN", offering.next());
  }

  private static void restarts(Side offering, Side answering) throws Exception {
    open(offering, answering, "on");
    offering.run("start", "restart");
    // whoever answered before
    Thread.sleep(3000);
    offering.run("text", "on", "still here");
    assertEquals("text on still here", answering.next());
    answering.run("text", "on", "me too");
    assertEquals("text on me too", offering.next());
  }

  private static void agreesOnAnId(Side offering, Side answering) throws Exception {
    offering.run("open", "seven", "7");
    answering.run("open", "seven", "7");
    offering.run("start");
    assertEquals("state seven OPEN", offering.next());
    assertEquals("state seven OPEN", answering.next());
    offering.run("text", "seven", "7");
    assertEquals("text seven 7", answering.next());
    answering.run("text", "seven", "8");
    assertEquals("text seven 8", offering.next());
  }

  private void hearsOfTheEnd(Side offering, Side answering) throws Exception {
    open(offering, answering, "short");
    offering.run("text", "short", "bye");
    offering.run("end");
    // Old web views don't tell the channels when the other side ends the connection, only that the link is gone. They can do that before the message is here.
    answering.waitFor("text short bye", answering == ours && IS_OLD ? "connection DISCONNECTED" : "state short CLOSED");
  }

  /** Each side's track in streams of its own, with ids that both libraries can say; ours is a tone, and Google's its real microphone if it may */
  private void speaks(Side offering, Side answering) throws Exception {
    offering.run("speak", "first-track", "first", "all");
    offering.run("start");
    assertEquals("speaker first-track first all", answering.next());
    // it's told in the middle of the answer, and there can't be a new offer before that's done
    answering.waitFor("connection CONNECTED");
    if (offering == ours) hears(googles, "true");
    // the line has a sender on that side too, so its id is the one that was made here, with both libraries
    answering.run("speak", "second-track", "second");
    answering.run("start");
    String speaker = offering.next();
    assertTrue(speaker, speaker.startsWith("speaker ") && speaker.endsWith(" second"));
    if (answering == ours) hears(googles, "true");
  }

  /** Google's library cuts such a tone to some 17 ms if it sends it itself, beside Opus */
  @Test
  public void aToneOfOursIsHeardAsLongAsAsked() throws Exception {
    MadeUp.quiet(((Ours) ours).peer.connection());
    ours.run("speak", "first-track", "first");
    ours.run("start");
    googles.waitFor("connection CONNECTED");
    // tones right at the start of the sound can be lost
    Thread.sleep(2_000);
    googles.run("ear");
    ours.run("dial", "1234567890", "100", "150");
    ours.waitFor("dialed true");
    Thread.sleep(4_000);
    googles.run("heard");
    String heard;
    do heard = googles.next(); while (!heard.startsWith("heard"));
    int[] lengths = Arrays.stream(heard.substring(6).split(" ")).mapToInt(Integer::parseInt).sorted().toArray();
    assertEquals(heard, 10, lengths.length);
    // what hears them adds some 40 ms at the end
    assertTrue(heard, lengths[5] >= 90 && lengths[5] <= 200);
  }

  /** Each side films, in red here and in green there; what's seen here has no color, as only the page could tell it */
  private void films(Side offering, Side answering) throws Exception {
    offering.run("film", "first-camera", "first");
    answering.run("film", "second-camera", "second");
    offering.run("start");
    googles.waitFor("sees red 4:3");
    ours.waitFor("sees something 4:3");
    // it's black there, and not the last picture
    ours.run("cover");
    googles.waitFor("sees black 4:3");
    ours.run("uncover");
    googles.waitFor("sees red 4:3");
  }

  /** A track ends with its source's capturer, and is live again with the next */
  @Test
  public void aSourceAndItsTrackSayTheSameOfThemselves() throws Exception {
    googles.run("states");
    ours.run("states");
    String theirs = googles.next();
    assertTrue(theirs, theirs.startsWith("states new"));
    assertEquals(theirs, ours.next());
  }

  /** The same frames with both libraries, which the apps make themselves; nothing may be seen of ours once they're covered */
  private void draws(Side offering, Side answering) throws Exception {
    ours.run("draw", "our-frames", "ours");
    googles.run("draw", "their-frames", "theirs");
    offering.run("start");
    googles.waitFor("sees green 4:3");
    ours.waitFor("sees something 4:3");
    ours.run("cover");
    googles.waitFor("sees black 4:3");
  }

  /**
   * Each side encrypts and the other decrypts, with Stream's encryption in Google's library: pictures both ways and our tone there; with another key; and with one that a side went on to by itself. What
   * can't be decrypted is seen by nobody, as each changes what it shows only once the other can't.
   */
  private void encrypts(Side offering, Side answering) throws Exception {
    assumeEncryption();
    for (Side it : new Side[] {ours, googles}) {
      it.run("encrypt", "3");
      it.run("key", "0", "a secret nobody may see");
    }
    ours.run("speak", "our-voice", "ours");
    // so that its offer has a line for sound; it may not record
    googles.run("speak", "their-voice", "theirs");
    ours.run("draw", "our-frames", "ours");
    googles.run("draw", "their-frames", "theirs");
    for (Side it : new Side[] {ours, googles}) it.run("seal");
    offering.run("start");
    googles.waitFor("connection CONNECTED");
    for (Side it : new Side[] {ours, googles}) it.run("unseal");
    googles.waitFor("cryptor receives video OK", "cryptor receives audio OK", "sees green 4:3");
    ours.waitFor("cryptor receives video OK", "sees something 4:3");
    hears(googles, "true");
    // another key, first for those who receive
    for (Side it : new Side[] {ours, googles}) it.run("key", "1", "another one");
    for (Side it : new Side[] {ours, googles}) it.run("use", "1");
    ours.run("cover");
    googles.waitFor("sees black 4:3");
    ours.run("uncover");
    googles.waitFor("sees green 4:3");
    // our side goes on to the next key by itself, and then theirs, and the other one follows
    ours.run("ratchet", "1");
    googles.waitFor("cryptor receives video KEYRATCHETED", "cryptor receives video OK");
    ours.run("cover");
    googles.waitFor("sees black 4:3");
    // and the other way round, with a key that nobody went on from yet
    for (Side it : new Side[] {ours, googles}) it.run("key", "2", "a third one");
    for (Side it : new Side[] {ours, googles}) it.run("use", "2");
    googles.run("export", "2");
    String before = keyOf(googles);
    googles.run("ratchet", "2");
    ours.waitFor("cryptor receives video KEYRATCHETED", "cryptor receives video OK");
    // ours works out the same key by itself, which takes a moment
    Thread.sleep(2_000);
    googles.run("export", "2");
    ours.run("export", "2", "receives video");
    String after = keyOf(googles);
    assertNotEquals(before, after);
    assertEquals(after, keyOf(ours));
    // a key that nobody has
    ours.run("use", "7");
    ours.waitFor("cryptor sends video MISSINGKEY");
    ours.run("uncover");
    Thread.sleep(2_000);
    assertTrue(googles.events.toString(), googles.events.stream().noneMatch(it -> it.startsWith("sees")));
  }

  /** Goes on only if the web view can encrypt; an older one has to say that it can't */
  private static void assumeEncryption() {
    String version = WebView.getCurrentWebViewPackage().versionName;
    if (Integer.parseInt(version.substring(0, version.indexOf('.'))) >= 109) return;
    assertThrows(UnsupportedOperationException.class, () -> FrameCryptorFactory.createFrameCryptorKeyProvider(true, new byte[] {1}, 0, new byte[0], -1, 16, false));
    assumeTrue("The web view can't encrypt: " + version, false);
  }

  /** What {@code side} tells of the key it was asked for */
  private static String keyOf(Side side) throws Exception {
    String it;
    do it = side.next(); while (!it.startsWith("key "));
    return it;
  }

  /** Pictures both ways in {@code codec}, each side's encrypted, for as long as it takes to see another one */
  private void encryptsPictures(String codec) throws Exception {
    assumeEncryption();
    for (Side it : new Side[] {ours, googles}) {
      it.run("encrypt", "0", "device");
      it.run("key", "0", "a secret nobody may see");
    }
    ours.run("draw", "our-frames", "ours");
    googles.run("draw", "their-frames", "theirs");
    googles.run("prefer", codec);
    ours.run("prefer", codec);
    String has = googles.next();
    assumeTrue("This device has no " + codec, has.equals("prefers true") && ours.next().equals("prefers true"));
    for (Side it : new Side[] {ours, googles}) it.run("seal");
    ours.run("start");
    googles.waitFor("connection CONNECTED");
    for (Side it : new Side[] {ours, googles}) it.run("unseal");
    googles.waitFor("cryptor receives video OK", "sees green 4:3");
    ours.waitFor("cryptor receives video OK", "sees something 4:3");
    for (Side it : new Side[] {ours, googles}) {
      it.run("codecs");
      it.waitFor("gets video/" + codec);
    }
    ours.run("cover");
    googles.waitFor("sees black 4:3");
    ours.run("uncover");
    googles.waitFor("sees green 4:3");
  }

  @Test
  public void encryptsVp9() throws Exception {
    encryptsPictures("VP9");
  }

  @Test
  public void encryptsH264() throws Exception {
    encryptsPictures("H264");
  }

  @Test
  public void encryptsIfWeOffer() throws Exception {
    weOffer(this::encrypts);
  }

  @Test
  public void encryptsIfGoogleOffers() throws Exception {
    googleOffers(this::encrypts);
  }

  /** Waits until {@code side} hears something, or nothing */
  private static void hears(Side side, String isLoud) throws Exception {
    long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(PATIENCE_S);
    do {
      side.run("listen");
      if (side.next().equals("loud " + isLoud)) return;
      Thread.sleep(200);
    } while (System.nanoTime() < end);
    throw new AssertionError("It wasn't loud " + isLoud + " for " + PATIENCE_S + " s");
  }

  private void weOffer(Trial it) throws Exception {
    it.run(ours, googles);
  }

  private void googleOffers(Trial it) throws Exception {
    it.run(googles, ours);
  }

  @Test
  public void carriesEverythingIfWeOffer() throws Exception {
    carriesEverything(ours, googles, ODD);
  }

  @Test
  public void carriesEverythingIfGoogleOffers() throws Exception {
    // its version 1.3.10 ends the app if it makes a channel with a label that isn't ASCII
    carriesEverything(googles, ours, "plain");
  }

  @Test
  public void losesNothingWhenWeClose() throws Exception {
    weOffer(BesideGoogleTest::losesNothingOnClosing);
  }

  /** Runs {@code it}, whose messages take some 2700 packets, on a network that loses the last of them for a moment */
  private void onABadLine(Trial it, Side offering, Side answering) throws Exception {
    try (Relay relay = new Relay(2500, 1000)) {
      ours.relay = googles.relay = relay;
      it.run(offering, answering);
      assertTrue("Nothing was lost on the way", relay.lost() > 0);
    }
  }

  /** The reset of a channel can overtake what was lost, and has to be asked for again then */
  @Test
  public void losesNothingOnABadLineWhenWeClose() throws Exception {
    onABadLine(BesideGoogleTest::losesNothingOnClosing, ours, googles);
  }

  @Test
  public void losesNothingOnABadLineWhenGoogleCloses() throws Exception {
    onABadLine(BesideGoogleTest::losesNothingOnClosing, googles, ours);
  }

  @Test
  public void losesNothingWhenGoogleCloses() throws Exception {
    googleOffers(BesideGoogleTest::losesNothingOnClosing);
  }

  @Test
  public void restartsIfWeOffer() throws Exception {
    weOffer(BesideGoogleTest::restarts);
  }

  @Test
  public void restartsIfGoogleOffers() throws Exception {
    googleOffers(BesideGoogleTest::restarts);
  }

  @Test
  public void agreesOnAnIdIfWeOffer() throws Exception {
    weOffer(BesideGoogleTest::agreesOnAnId);
  }

  @Test
  public void agreesOnAnIdIfGoogleOffers() throws Exception {
    googleOffers(BesideGoogleTest::agreesOnAnId);
  }

  @Test
  public void bothHearWhoSpeaksIfWeOffer() throws Exception {
    weOffer(this::speaks);
  }

  @Test
  public void bothHearWhoSpeaksIfGoogleOffers() throws Exception {
    googleOffers(this::speaks);
  }

  @Test
  public void bothSeeEachOtherIfWeOffer() throws Exception {
    weOffer(this::films);
  }

  @Test
  public void bothSeeEachOtherIfGoogleOffers() throws Exception {
    googleOffers(this::films);
  }

  @Test
  public void framesOfTheAppArriveIfWeOffer() throws Exception {
    weOffer(this::draws);
  }

  @Test
  public void framesOfTheAppArriveIfGoogleOffers() throws Exception {
    googleOffers(this::draws);
  }

  @Test
  public void googleHearsThatWeEndIt() throws Exception {
    weOffer(this::hearsOfTheEnd);
  }

  @Test
  public void weHearThatGoogleEndsIt() throws Exception {
    googleOffers(this::hearsOfTheEnd);
  }
}
