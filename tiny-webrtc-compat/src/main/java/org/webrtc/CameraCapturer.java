/*
 *  Copyright 2016 The WebRTC project authors. All Rights Reserved.
 *
 *  Use of this source code is governed by a BSD-style license
 *  that can be found in the LICENSE file in the root of the source
 *  tree. An additional intellectual property rights grant can be found
 *  in the file PATENTS.  All contributing project authors may
 *  be found in the AUTHORS file in the root of the source tree.
 */

package org.webrtc;

import android.content.Context;
import androidx.annotation.Nullable;
import java.util.Arrays;
import java.util.List;
import org.morethansolitaire.tinywebrtc.engine.RtcVideoSource;

/** A camera of the device, which the web view opens. Its pictures only go to a {@link VideoSource}, and stay in the web view. */
abstract class CameraCapturer implements CameraVideoCapturer {
  /** What the log says for it */
  private static final String TAG = "CameraCapturer";

  /** The cameras there are */
  private final CameraEnumerator enumerator;

  /** Hears of the camera, or null */
  @Nullable private final CameraEventsHandler events;

  /** The camera's name, or that of the one it was switched to; guarded by this */
  private String name;

  /** What gets the pictures, or null before {@link #initialize}; guarded by this */
  private VideoSource source;

  /** Whether the app has it on; guarded by this */
  private boolean isOn;

  /** The number of the last start, as {@link RtcVideoSource#start} gave it; what's told of an earlier one is over; guarded by this */
  private int start;

  /** What the app wants of the pictures; guarded by this */
  private int width, height, frameRate;

  /** Hears how switching to another camera goes, and to which one, while that's done; guarded by this */
  private CameraSwitchHandler switching;

  /** The name of the camera from before that; guarded by this */
  private String before;

  /** The camera {@code name}, one of those of {@code enumerator} */
  CameraCapturer(String name, @Nullable CameraEventsHandler events, CameraEnumerator enumerator) {
    this.name = name;
    this.events = events;
    this.enumerator = enumerator;
    List<String> all = Arrays.asList(enumerator.getDeviceNames());
    if (all.isEmpty()) throw new RuntimeException("No cameras attached.");
    if (!all.contains(name)) throw new IllegalArgumentException("Camera name " + name + " does not match any known camera device.");
  }

  /** Android's id of the camera {@code name} */
  abstract String idOf(String name);

  /** Has the pictures go to the source that has {@code capturerObserver}; an observer of the app's own throws an {@link UnsupportedOperationException} */
  @Override
  public synchronized void initialize(SurfaceTextureHelper surfaceTextureHelper, Context applicationContext, CapturerObserver capturerObserver) {
    if (!(capturerObserver instanceof VideoSource.Observer)) {
      throw Unavailable.refuse("CapturerObserver of the app's own", "the camera's pictures stay in the web view, so nothing but VideoSource.getCapturerObserver() can get them");
    }
    source = ((VideoSource.Observer) capturerObserver).source();
  }

  /** Opens the camera; the web view takes the nearest size it has */
  @Override
  public synchronized void startCapture(int width, int height, int framerate) {
    if (source == null) throw new RuntimeException("CameraCapturer must be initialized before calling startCapture.");
    if (isOn) {
      Logging.w(TAG, "Session already open");
      return;
    }
    source.checkCamera();
    isOn = true;
    this.width = width;
    this.height = height;
    frameRate = framerate;
    if (events != null) events.onCameraOpening(name);
    open();
  }

  /** Has the page open the camera {@link #name} */
  private void open() {
    start = source.its.start(idOf(name), enumerator.isFrontFacing(name), width, height, frameRate, listener);
  }

  /** Whether what's told of the start with this number doesn't count any more, as the app stopped it or wanted something else since; needs the lock */
  private boolean isOver(int start) {
    return !isOn || start != this.start;
  }

  /** Follows the camera; on the factory's thread */
  private final RtcVideoSource.CameraListener listener = new RtcVideoSource.CameraListener() {
    @Override
    public void onOpen(int start) {
      CameraSwitchHandler handler;
      boolean isFront;
      synchronized (CameraCapturer.this) {
        if (isOver(start)) return;
        handler = switching;
        switching = null;
        isFront = enumerator.isFrontFacing(name);
      }
      if (handler != null) handler.onCameraSwitchDone(isFront);
    }

    @Override
    public void onFrames(int start) {
      synchronized (CameraCapturer.this) {
        if (isOver(start)) return;
      }
      if (events != null) events.onFirstFrameAvailable();
    }

    @Override
    public void onRefused(int start, String reason) {
      CameraSwitchHandler handler;
      synchronized (CameraCapturer.this) {
        if (isOver(start)) return;
        handler = switching;
        switching = null;
        // the one from before is closed by now
        if (handler != null) name = before;
        isOn = false;
      }
      if (handler != null) handler.onCameraSwitchError(reason);
      if (events != null) events.onCameraError(reason);
    }

    @Override
    public void onLost(int start, String reason) {
      CameraSwitchHandler handler;
      synchronized (CameraCapturer.this) {
        if (isOver(start)) return;
        handler = switching;
        switching = null;
        isOn = false;
      }
      if (handler != null) handler.onCameraSwitchError(reason);
      if (events == null) return;
      events.onCameraDisconnected();
      events.onCameraClosed();
    }

    @Override
    public void onClosed() {
      if (events != null) events.onCameraClosed();
    }
  };

  /** Closes the camera. Unlike with Google's library, this doesn't wait until it's closed, as the web view needs the main thread for that; the events tell. */
  @Override
  public void stopCapture() {
    CameraSwitchHandler handler;
    synchronized (this) {
      if (!isOn) return;
      isOn = false;
      handler = switching;
      switching = null;
      source.its.stop();
    }
    if (handler != null) handler.onCameraSwitchError("The camera was stopped.");
  }

  /** Opens the camera again with another size */
  @Override
  public synchronized void changeCaptureFormat(int width, int height, int framerate) {
    if (!isOn) return;
    this.width = width;
    this.height = height;
    frameRate = framerate;
    open();
  }

  /** Same as {@link #stopCapture} */
  @Override
  public void dispose() {
    stopCapture();
  }

  @Override
  public boolean isScreencast() {
    return false;
  }

  @Override
  public synchronized boolean isCapturing() {
    return isOn;
  }

  /** Goes on with the next camera; {@code switchEventsHandler} can be null */
  @Override
  public void switchCamera(CameraSwitchHandler switchEventsHandler) {
    List<String> all = Arrays.asList(enumerator.getDeviceNames());
    if (all.size() < 2) {
      refuse(switchEventsHandler, "No camera to switch to.");
      return;
    }
    String next;
    synchronized (this) {
      next = all.get((all.indexOf(name) + 1) % all.size());
    }
    switchCamera(switchEventsHandler, next);
  }

  /** Goes on with the camera {@code cameraName}; {@code switchEventsHandler} can be null */
  @Override
  public void switchCamera(CameraSwitchHandler switchEventsHandler, String cameraName) {
    if (!Arrays.asList(enumerator.getDeviceNames()).contains(cameraName)) {
      refuse(switchEventsHandler, "Attempted to switch to unknown camera device " + cameraName);
      return;
    }
    synchronized (this) {
      if (isOn && switching == null) {
        // without a handler, this one, so that a second switch waits for the first all the same
        switching = switchEventsHandler != null ? switchEventsHandler : SILENT;
        before = name;
        name = cameraName;
        open();
        return;
      }
    }
    refuse(switchEventsHandler, "Camera switch already in progress, or the camera is not running.");
  }

  /** Hears nothing */
  private static final CameraSwitchHandler SILENT = new CameraSwitchHandler() {
    @Override
    public void onCameraSwitchDone(boolean isFrontCamera) {}

    @Override
    public void onCameraSwitchError(String errorDescription) {}
  };

  /** Tells {@code handler}, if there's one, that switching isn't possible because of {@code reason} */
  private static void refuse(@Nullable CameraSwitchHandler handler, String reason) {
    Logging.e(TAG, reason);
    if (handler != null) handler.onCameraSwitchError(reason);
  }
}
