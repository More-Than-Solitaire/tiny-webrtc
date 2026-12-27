package org.webrtc;

import java.util.ArrayList;
import java.util.List;
import org.morethansolitaire.tinywebrtc.engine.RtcCodec;
import org.morethansolitaire.tinywebrtc.engine.RtcExtension;
import org.morethansolitaire.tinywebrtc.engine.RtcParameters;
import org.morethansolitaire.tinywebrtc.engine.RtcTransceiver;

/** What both sides agreed on for a line, in Google's words */
final class AgreedParameters {
  /** Not for objects */
  private AgreedParameters() {}

  /** Those of {@code line}, with the {@code encodings} and the {@code preference} of whoever sends or receives in it */
  static RtpParameters of(RtcTransceiver line, List<RtpParameters.Encoding> encodings, RtpParameters.DegradationPreference preference) {
    RtcParameters agreed = line.parameters();
    List<RtpParameters.Codec> codecs = new ArrayList<>();
    for (RtcCodec it : agreed.codecs) {
      String name = it.mimeType.substring(it.mimeType.indexOf('/') + 1);
      codecs.add(new RtpParameters.Codec(it.payloadType, name, Lines.typeOf(line), it.clockRate, it.channels == 0 ? null : it.channels, Codecs.split(it.parameters)));
    }
    List<RtpParameters.HeaderExtension> extensions = new ArrayList<>();
    for (RtcExtension it : agreed.extensions) extensions.add(new RtpParameters.HeaderExtension(it.uri, it.id, it.isEncrypted));
    return new RtpParameters("", preference, new RtpParameters.Rtcp("", agreed.getHasShortReports()), extensions, encodings, codecs);
  }
}
