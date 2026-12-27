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

/**
 * A camera of the device, which the web view opens. Its pictures go to a {@link VideoSource}, and stay in the web view. For a {@link VideoProcessor} or a {@link CapturerObserver} of the
 * app's own, an {@link OwnCapturer} films instead.
 */
abstract class CameraCapturer implements CameraVideoCapturer {
  /** What the log says for it */
  private static final String TAG = "CameraCapturer";

  /** How long a camera of the app's own process gets to close before its thread ends, in milliseconds */
  private static final int CLOSING_MS = 5000;

  /** The cameras there are */
  private final CameraEnumerator enumerator;

  /** Hears of the camera, or null */
  @Nullable private final CameraEventsHandler events;

  /** The camera's name, or that of the one it was switched to; guarded by this */
  private String name;

  /** What gets the pictures, or null before {@link #initialize}; guarded by this */
  private CapturerObserver observer;

  /** The source that has {@link #observer}, or null if that's the app's own; guarded by this */
  @Nullable private VideoSource source;

  /** What an {@link OwnCapturer} needs besides; guarded by this */
  private Context context;

  /** See {@link #context}; null if the app gave none, and one for this is made if it's needed */
  @Nullable private SurfaceTextureHelper helper;

  /** Whether {@link #helper} was made for this, and not by the app; guarded by this */
  private boolean ownsHelper;

  /** Films in the web view's place, or null if nothing does; guarded by this, but only called without the lock, as it calls the app while it holds its own */
  @Nullable private OwnCapturer own;

  /** How many times the web view still has to say that it closed the camera; guarded by this */
  private int closing;

  /** Who makes {@link #own} once the web view has closed the camera, or null while nothing waits for that; guarded by this */
  @Nullable private OwnCapturer.Maker next;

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

  /** Has the pictures go to {@code capturerObserver}, that of a {@link VideoSource} or the app's own */
  @Override
  public synchronized void initialize(SurfaceTextureHelper surfaceTextureHelper, Context applicationContext, CapturerObserver capturerObserver) {
    observer = capturerObserver;
    source = capturerObserver instanceof VideoSource.Observer ? ((VideoSource.Observer) capturerObserver).source() : null;
    context = applicationContext;
    helper = surfaceTextureHelper;
  }

  /** Opens the camera; the web view takes the nearest size it has */
  @Override
  public void startCapture(int width, int height, int framerate) {
    if (isCapturing()) {
      Logging.w(TAG, "Session already open");
      return;
    }
    settle();
    OwnCapturer films;
    synchronized (this) {
      if (observer == null) throw new RuntimeException("CameraCapturer must be initialized before calling startCapture.");
      this.width = width;
      this.height = height;
      frameRate = framerate;
      // first, so that a processor that's set right now either is seen below or finds this one
      if (source != null) source.films(this);
      OwnCapturer.Maker maker = observer.ownCapturer();
      isOn = true;
      if (maker == null) {
        if (events != null) events.onCameraOpening(name);
        open();
        return;
      }
      films = make(maker);
    }
    run(films);
  }

  /** What films in the web view's place, made by {@code maker}, or null if that takes OpenGL and there's none; needs the lock */
  @Nullable
  private OwnCapturer make(OwnCapturer.Maker maker) {
    Unavailable.ignore("A camera with a VideoProcessor, or a CapturerObserver of the app's own",
        "the app films by itself then, and what it sends goes into the web view as JPEG, which a mid-range phone can do 30 times a second at 720 by 1280 and 12 times at 1080 by 2400. "
            + "Without them, the web view films, and nothing is copied");
    if (helper == null) {
      helper = SurfaceTextureHelper.create("CameraThread", null);
      ownsHelper = helper != null;
    }
    if (helper == null) return null;
    own = maker.make(name, events, enumerator, this instanceof Camera2Capturer, isTexture());
    own.initialize(helper, context != null ? context : ContextUtils.getApplicationContext(), observer);
    return own;
  }

  /** Has {@code films} film, or tells the app that it can't if it's null; without the lock */
  private void run(@Nullable OwnCapturer films) {
    int width, height, frameRate;
    synchronized (this) {
      width = this.width;
      height = this.height;
      frameRate = this.frameRate;
      if (films == null) isOn = false;
    }
    if (films == null) {
      if (events != null) events.onCameraError("There's no OpenGL to film with.");
      return;
    }
    films.startCapture(width, height, frameRate);
    boolean isOver;
    synchronized (this) {
      isOver = own != films;
    }
    // the app stopped it before it had begun, so that one found nothing to stop
    if (isOver) films.stopCapture();
  }

  /** Lets go of what filmed in the web view's place and doesn't any more, such as after an error, and goes on with the camera that the app switched it to; without the lock */
  private void settle() {
    OwnCapturer last = filming();
    if (last == null || last.isCapturing()) return;
    String at = last.getCameraName();
    synchronized (this) {
      if (own != last) return;
      name = at;
      own = null;
    }
  }

  /** Whether the app wants frames as textures */
  abstract boolean isTexture();

  /**
   * The app wants pixels from now on, for which {@code maker} makes what films; if the web view has the camera, it closes that first. Returns what still has to be run, or null: it tells
   * the app that switching cameras failed, which can take as long as the app wants.
   */
  @Nullable
  Runnable goOwn(OwnCapturer.Maker maker) {
    CameraSwitchHandler handler;
    synchronized (this) {
      if (!isOn || own != null) return null;
      isOn = false;
      next = maker;
      handler = switching;
      switching = null;
      if (handler != null) name = before;
      close();
    }
    return handler == null ? null : () -> handler.onCameraSwitchError("A VideoProcessor was set, for which the camera opens again.");
  }

  /** Goes on without the web view once that has closed the camera, if that's what it was closed for */
  private void goOn() {
    OwnCapturer films;
    synchronized (this) {
      closing--;
      if (next == null || closing > 0) return;
      isOn = true;
      films = make(next);
      next = null;
    }
    run(films);
  }

  /** Has the page close the camera; needs the lock */
  private void close() {
    closing++;
    source.its.stop();
    source.filmed(this);
  }

  /** Has the page open the camera {@link #name} */
  private void open() {
    // now and not once it's open, as a last picture of the one before can still come, and an app would find its source ended with it
    source.tell(true);
    start = source.its.start(idOf(name), enumerator.isFrontFacing(name), width, height, frameRate, listener);
  }

  /** Whether what's told of the start with this number doesn't count any more, as the app stopped it or wanted something else since; needs the lock */
  private boolean isOver(int start) {
    return !isOn || own != null || start != this.start;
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
        source.filmed(CameraCapturer.this);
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
        source.filmed(CameraCapturer.this);
      }
      if (handler != null) handler.onCameraSwitchError(reason);
      if (events == null) return;
      events.onCameraDisconnected();
      events.onCameraClosed();
    }

    @Override
    public void onClosed() {
      if (events != null) events.onCameraClosed();
      goOn();
    }
  };

  /** Closes the camera. Unlike with Google's library, this doesn't wait until it's closed, as the web view needs the main thread for that; the events tell. */
  @Override
  public void stopCapture() {
    CameraSwitchHandler handler;
    OwnCapturer films = filming();
    // before it's let go of below, while it still knows which camera the app switched it to
    String at = films != null ? films.getCameraName() : null;
    synchronized (this) {
      // the web view closes the camera already, and nothing goes on after that
      next = null;
      if (!isOn) return;
      isOn = false;
      handler = switching;
      switching = null;
      films = own;
      own = null;
      if (films == null) {
        close();
      } else {
        if (at != null) name = at;
        if (source != null) source.filmed(this);
      }
    }
    if (films != null) films.stopCapture();
    if (handler != null) handler.onCameraSwitchError("The camera was stopped.");
  }

  /** Opens the camera again with another size */
  @Override
  public void changeCaptureFormat(int width, int height, int framerate) {
    OwnCapturer films;
    synchronized (this) {
      this.width = width;
      this.height = height;
      frameRate = framerate;
      films = own;
      if (films == null && isOn) open();
    }
    if (films != null && films.isCapturing()) films.changeCaptureFormat(width, height, framerate);
  }

  /** Same as {@link #stopCapture} */
  @Override
  public void dispose() {
    stopCapture();
    SurfaceTextureHelper over;
    synchronized (this) {
      if (!ownsHelper) return;
      ownsHelper = false;
      over = helper;
      helper = null;
    }
    // its thread has to hear first that the camera is closed, which takes some 100 ms
    over.getHandler().postDelayed(over::dispose, CLOSING_MS);
  }

  @Override
  public boolean isScreencast() {
    return false;
  }

  @Override
  public boolean isCapturing() {
    OwnCapturer films = filming();
    if (films != null) return films.isCapturing();
    synchronized (this) {
      return isOn || next != null;
    }
  }

  /** Goes on with the next camera; {@code switchEventsHandler} can be null */
  @Override
  public void switchCamera(CameraSwitchHandler switchEventsHandler) {
    OwnCapturer films = filming();
    if (films != null) {
      films.switchCamera(switchEventsHandler);
      return;
    }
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
    OwnCapturer films = filming();
    if (films != null) {
      films.switchCamera(switchEventsHandler, cameraName);
      return;
    }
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

  /** What films in the web view's place, or null if nothing does */
  @Nullable
  private synchronized OwnCapturer filming() {
    return own;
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
