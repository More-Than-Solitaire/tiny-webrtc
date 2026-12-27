package org.webrtc;

import android.os.Looper;
import androidx.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.morethansolitaire.tinywebrtc.engine.FactoryPage;

/** What the web view can encode and decode. A page is asked before the app wants to know, as Google's getters have to answer at once. */
final class Codecs {
  /** For how long somebody may wait for a page, in ms, which has to start first */
  private static final long PATIENCE_MS = 10_000;

  /** Gives the factory's page */
  private final Pictures.Pages pages;

  /** Where the answer comes, and where the app's observers are called */
  private final WebRtcThread thread;

  /** The page that was asked, or null if there's none or it's gone; guarded by this */
  @Nullable private FactoryPage asked;

  /** What a page said: `send` and `receive`, each with what the web has of `audio` and `video`, and whether a line `prefers` codecs, or null before; written once, holding this */
  @Nullable private volatile JSONObject all;

  /** Those of the pages that {@code pages} gives, whose answers come on {@code thread} */
  Codecs(Pictures.Pages pages, WebRtcThread thread) {
    this.pages = pages;
    this.thread = thread;
  }

  /** Asks the factory's page, unless it was asked before or another one answered; not while holding the factory's lock */
  void ask() {
    if (all != null) return;
    // before the lock, as that takes the factory's
    FactoryPage page = pages.get();
    synchronized (this) {
      if (asked == page) return;
      asked = page;
    }
    page.run("tellCodecs()");
  }

  /** The page said {@code json}; on the factory's thread */
  synchronized void tell(String json) {
    try {
      all = new JSONObject(json);
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
    notifyAll();
  }

  /** {@code page} is gone, so whoever waits for its answer asks the next one */
  synchronized void gone(FactoryPage page) {
    if (asked != page) return;
    asked = null;
    notifyAll();
  }

  /** Waits until a page has answered, or the last one that was asked had its time */
  private void await() {
    while (all == null) {
      ask();
      synchronized (this) {
        FactoryPage page = asked;
        long end = System.nanoTime() + PATIENCE_MS * 1_000_000;
        // it may have gone before it was noted as asked, and then nobody tells
        while (all == null && page != null && asked == page && page.isAlive()) {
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
    JSONObject all = this.all;
    if (all == null) {
      Unavailable.ignore("Codecs other than VP8, VP9 and Opus", "the web view hasn't said yet which it has, and neither the main thread nor an observer can wait for it");
      return new RtpCapabilities(basic(kind), Collections.emptyList());
    }
    try {
      JSONObject it = all.getJSONObject(sends ? "send" : "receive").getJSONObject(kind == MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO ? "audio" : "video");
      List<RtpCapabilities.CodecCapability> codecs = new ArrayList<>();
      JSONArray list = it.getJSONArray("codecs");
      for (int i = 0; i < list.length(); i++) codecs.add(read(list.getJSONObject(i), kind));
      List<RtpCapabilities.HeaderExtensionCapability> extensions = new ArrayList<>();
      list = it.getJSONArray("headerExtensions");
      // the web doesn't say its numbers
      for (int i = 0; i < list.length(); i++) extensions.add(new RtpCapabilities.HeaderExtensionCapability(list.getJSONObject(i).getString("uri"), i + 1, false));
      return new RtpCapabilities(codecs, extensions);
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Why a line of {@code kind} can't prefer {@code codecs}, or null if it can as far as is known */
  String refusal(List<RtpCapabilities.CodecCapability> codecs, MediaStreamTrack.MediaType kind) {
    for (RtpCapabilities.CodecCapability it : codecs) {
      if (it.kind != kind || it.name == null) return "Invalid codec preferences: " + it.name + " isn't for this line";
    }
    JSONObject known = all;
    if (known == null) return null;
    if (!known.optBoolean("prefers")) return "The web view chooses the codecs before Chrome 76";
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

  /** One codec, as the web has it. Payload types are always 0, as only a description gives them. */
  private static RtpCapabilities.CodecCapability read(JSONObject it, MediaStreamTrack.MediaType kind) throws JSONException {
    String type = it.getString("mimeType");
    return new RtpCapabilities.CodecCapability(0, type.substring(type.indexOf('/') + 1), kind, it.getInt("clockRate"), it.has("channels") ? it.getInt("channels") : null, type,
        split(it.optString("sdpFmtpLine")));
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

  /** {@code codecs} as a part of a script */
  static String script(List<RtpCapabilities.CodecCapability> codecs) {
    JSONArray all = new JSONArray();
    for (RtpCapabilities.CodecCapability it : codecs) {
      try {
        all.put(new JSONObject().put("name", it.name).put("clockRate", it.clockRate).put("channels", it.numChannels).put("parameters", new JSONObject(parameters(it))));
      } catch (JSONException e) {
        throw new IllegalArgumentException(e);
      }
    }
    return "JSON.parse(" + FactoryPage.quote(all.toString()) + ")";
  }
}
