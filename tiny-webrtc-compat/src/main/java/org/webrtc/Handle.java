package org.webrtc;

/** Whether the app may still use an object of Google's API. Several of them can stand for the same track or line, which goes on without them. */
final class Handle {
  /** What an exception calls the object */
  private final String name;

  /** Whether {@link #dispose} was called; guarded by this */
  private boolean disposed;

  /** The handle of an object of the class {@code name} */
  Handle(String name) {
    this.name = name;
  }

  /** Throws an {@link IllegalStateException} if the app gave the object up, as Google's library does */
  void check() {
    if (isDisposed()) throw new IllegalStateException(name + " has been disposed.");
  }

  /** Whether the app gave the object up */
  synchronized boolean isDisposed() {
    return disposed;
  }

  /** Takes note that the app gives the object up; true the first time */
  synchronized boolean dispose() {
    boolean isFirst = !disposed;
    disposed = true;
    return isFirst;
  }
}
