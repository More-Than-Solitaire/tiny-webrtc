package org.webrtc;

/** Pictures; there's nothing that makes one yet */
public class VideoTrack extends MediaStreamTrack {
  /** Throws an {@link UnsupportedOperationException} */
  public VideoTrack(long nativeTrack) {
    super(nativeTrack);
  }

  /** See {@link MediaStreamTrack#MediaStreamTrack(TrackState, boolean)} */
  VideoTrack(TrackState its, boolean isOwn) {
    super(its, isOwn);
  }

  @Override
  public void dispose() {
    super.dispose();
  }
}
