package org.webrtc;

/** Stands for the decoders of the web view, which chooses by itself, also those of the device */
public class SoftwareVideoDecoderFactory implements VideoDecoderFactory {
  /** Those that every web view has */
  @Override
  public VideoCodecInfo[] getSupportedCodecs() {
    return WebCodecs.all();
  }

  /** Throws an {@link UnsupportedOperationException} */
  @Override
  public VideoDecoder createDecoder(VideoCodecInfo info) {
    throw WebCodecs.refusal();
  }
}
