package org.webrtc;

import android.os.Looper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** What the web view can encode and decode. The page is asked once, and Google's getters want to know at once. */
final class Codecs {
  /** For how long somebody may wait for the page, in s, which has to start first */
  private static final long PATIENCE_S = 10;

  /** Gives the factory's page */
  private final Pictures.Pages pages;

  /** Open once the page has said it */
  private final CountDownLatch told = new CountDownLatch(1);

  /** Whether the page was asked; guarded by this */
  private boolean isAsked;

  /** What the page said: `send` and `receive`, each with what the web has of `audio` and `video`, and whether a line `prefers` codecs, or null before; written once */
  private volatile JSONObject all;

  /** Those of the pages that {@code pages} gives */
  Codecs(Pictures.Pages pages) {
    this.pages = pages;
  }

  /** Asks the page, unless it was asked before */
  synchronized void ask() {
    if (isAsked) return;
    isAsked = true;
    pages.get().run("tellCodecs()");
  }

  /** The page said {@code json}; on the factory's thread */
  void tell(String json) {
    try {
      all = new JSONObject(json);
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
    told.countDown();
  }

  /** What can be sent, or received, of {@code kind}. On the main thread, where the page can't answer meanwhile, it's what all web views have if the page hasn't said it yet. */
  RtpCapabilities get(boolean sends, MediaStreamTrack.MediaType kind) {
    ask();
    if (Looper.myLooper() != Looper.getMainLooper()) {
      try {
        told.await(PATIENCE_S, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
    if (all == null) {
      Unavailable.ignore("Codecs other than VP8, VP9 and Opus", "the web view hasn't said yet which it has, and the main thread can't wait for it");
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
    return "JSON.parse(" + HiddenPage.quote(all.toString()) + ")";
  }
}
