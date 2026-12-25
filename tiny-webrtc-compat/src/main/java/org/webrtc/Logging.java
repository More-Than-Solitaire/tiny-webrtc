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
import androidx.annotation.Nullable;
import java.util.EnumSet;

/**
 * The log of WebRTC. Only what Java code logs goes through it, as a web view keeps its WebRTC's own log to itself.
 */
public class Logging {
  /** What {@link #initialize} was given, or null before that */
  private static LoggingConfig config;

  /** The least that Android's log gets if there's no {@link LoggingConfig} */
  private static volatile Severity debugSeverity;

  /** Hears every message besides, from {@link #injectedSeverity} on; null is nobody */
  @Nullable private static volatile Loggable injected;

  /** See {@link #injected} */
  private static volatile Severity injectedSeverity;

  /** What {@link #enableTracing} takes */
  @Deprecated
  public enum TraceLevel {
    TRACE_NONE(0x0000),
    TRACE_STATEINFO(0x0001),
    TRACE_WARNING(0x0002),
    TRACE_ERROR(0x0004),
    TRACE_CRITICAL(0x0008),
    TRACE_APICALL(0x0010),
    TRACE_DEFAULT(0x00ff),
    TRACE_MODULECALL(0x0020),
    TRACE_MEMORY(0x0100),
    TRACE_TIMER(0x0200),
    TRACE_STREAM(0x0400),
    TRACE_DEBUG(0x0800),
    TRACE_INFO(0x1000),
    TRACE_TERSEINFO(0x2000),
    TRACE_ALL(0xffff);

    /** The bit */
    public final int level;

    /** See {@link #level} */
    TraceLevel(int level) {
      this.level = level;
    }
  }

  /** Has {@code loggable} hear every message from {@code severity} on, or nobody if it's null, for {@link PeerConnectionFactory#initialize} */
  static void inject(@Nullable Loggable loggable, @Nullable Severity severity) {
    injectedSeverity = severity;
    injected = loggable;
  }

  /** Does nothing, as Android's log has the thread of each message; Google removed it since */
  public static void enableLogThreads() {}

  /** Does nothing, as Android's log has the time of each message; Google removed it since */
  public static void enableLogTimeStamps() {}

  /** Does nothing; Google removed it since */
  @Deprecated
  public static void enableTracing(String path, EnumSet<TraceLevel> levels) {}

  /** Has Android's log get the messages from {@code severity} on, unless there's a {@link LoggingConfig}; Google removed it since */
  public static void enableLogToDebugOutput(Severity severity) {
    debugSeverity = severity;
  }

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
    Severity least = config == null || config.debugSeverity == null ? debugSeverity : config.debugSeverity;
    if (least == null) least = Severity.LS_INFO;
    if (severity != Severity.LS_NONE && severity.compareTo(least) >= 0) Log.println(priority(severity), tag, message);
    Loggable also = injected;
    Severity leastForIt = injectedSeverity;
    if (also != null && (leastForIt == null || severity.compareTo(leastForIt) >= 0)) also.onLogMessage(message, severity, tag);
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
