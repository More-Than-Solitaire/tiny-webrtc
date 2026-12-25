/*
 *  Copyright 2013 The WebRTC project authors. All Rights Reserved.
 *
 *  Use of this source code is governed by a BSD-style license
 *  that can be found in the LICENSE file in the root of the source
 *  tree. An additional intellectual property rights grant can be found
 *  in the file PATENTS.  All contributing project authors may
 *  be found in the AUTHORS file in the root of the source tree.
 */

package org.webrtc;

import android.util.Log;

/**
 * The log of WebRTC. Only what Java code logs goes through it, as a web view keeps its WebRTC's own log to itself.
 */
public class Logging {
  /** What {@link #initialize} was given, or null before that */
  private static LoggingConfig config;

  /** How much a message matters */
  public enum Severity { LS_VERBOSE, LS_INFO, LS_WARNING, LS_ERROR, LS_NONE }

  /** Logs as {@code config} says from now on; false if it was called before, and then nothing changes */
  public static synchronized boolean initialize(LoggingConfig config) {
    if (config == null) throw new IllegalArgumentException("config may not be null.");
    if (Logging.config != null) return false;
    Logging.config = config;
    return true;
  }

  /** What {@link #initialize} was given, or null before that */
  private static synchronized LoggingConfig config() {
    return config;
  }

  /** Logs {@code message}, in Android's log unless {@link LoggingConfig.Builder#setDebugSeverity} says otherwise, and in the sinks there are */
  public static void log(Severity severity, String tag, String message) {
    if (tag == null || message == null) throw new IllegalArgumentException("Logging tag or message may not be null.");
    LoggingConfig config = config();
    Severity least = config == null || config.debugSeverity == null ? Severity.LS_INFO : config.debugSeverity;
    if (severity != Severity.LS_NONE && severity.compareTo(least) >= 0) Log.println(priority(severity), tag, message);
    if (config == null) return;
    Severity leastForSinks = config.minSeverity == null ? Severity.LS_INFO : config.minSeverity;
    if (severity.compareTo(leastForSinks) < 0) return;
    // Google's messages end with a line break
    for (Loggable sink : config.sinks) sink.onLogMessage(message + "\n", severity, tag);
  }

  /** What Android's log calls {@code severity} */
  private static int priority(Severity severity) {
    switch (severity) {
      case LS_ERROR: return Log.ERROR;
      case LS_WARNING: return Log.WARN;
      case LS_INFO: return Log.INFO;
      default: return Log.VERBOSE;
    }
  }

  /** Logs {@code message} as {@link Severity#LS_INFO} */
  public static void d(String tag, String message) {
    log(Severity.LS_INFO, tag, message);
  }

  /** Logs {@code message} as an error */
  public static void e(String tag, String message) {
    log(Severity.LS_ERROR, tag, message);
  }

  /** Logs {@code message} as a warning */
  public static void w(String tag, String message) {
    log(Severity.LS_WARNING, tag, message);
  }

  /** Logs {@code message} and {@code e} as errors */
  public static void e(String tag, String message, Throwable e) {
    log(Severity.LS_ERROR, tag, message);
    log(Severity.LS_ERROR, tag, Log.getStackTraceString(e));
  }

  /** Logs {@code message} and {@code e} as warnings */
  public static void w(String tag, String message, Throwable e) {
    log(Severity.LS_WARNING, tag, message);
    log(Severity.LS_WARNING, tag, Log.getStackTraceString(e));
  }

  /** Logs {@code message} as {@link Severity#LS_VERBOSE} */
  public static void v(String tag, String message) {
    log(Severity.LS_VERBOSE, tag, message);
  }
}
