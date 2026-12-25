/*
 *  Copyright 2018 The WebRTC project authors. All Rights Reserved.
 *
 *  Use of this source code is governed by a BSD-style license
 *  that can be found in the LICENSE file in the root of the source
 *  tree. An additional intellectual property rights grant can be found
 *  in the file PATENTS.  All contributing project authors may
 *  be found in the AUTHORS file in the root of the source tree.
 */

package org.webrtc;

import java.util.List;

/** A certificate as a text. A web view neither takes one nor gives its own away, so this only keeps what the app has. */
public class RtcCertificatePem {
  /** The private key in PEM */
  public final String privateKey;

  /** The certificate in PEM */
  public final String certificate;

  /** The certificate with these texts */
  public RtcCertificatePem(String privateKey, String certificate) {
    this.privateKey = privateKey;
    this.certificate = certificate;
  }

  /** Throws an {@link UnsupportedOperationException} */
  public List<DtlsFingerprint> getFingerprints() {
    throw refusal();
  }

  /** Throws an {@link UnsupportedOperationException} */
  public static RtcCertificatePem generateCertificate() {
    throw refusal();
  }

  /** Throws an {@link UnsupportedOperationException} */
  public static RtcCertificatePem generateCertificate(PeerConnection.KeyType keyType) {
    throw refusal();
  }

  /** Throws an {@link UnsupportedOperationException} */
  public static RtcCertificatePem generateCertificate(long expires) {
    throw refusal();
  }

  /** Throws an {@link UnsupportedOperationException} */
  public static RtcCertificatePem generateCertificate(PeerConnection.KeyType keyType, long expires) {
    throw refusal();
  }

  /** Why none of this can be done */
  static UnsupportedOperationException refusal() {
    return Unavailable.refuse("RtcCertificatePem", "a web view only uses certificates it made itself, and doesn't give them away");
  }
}
