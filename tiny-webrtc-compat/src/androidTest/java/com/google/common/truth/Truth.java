package com.google.common.truth;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Stands in for Truth, of which Google's tests only use what's here, so that their files can stay as they are */
public final class Truth {
  /** What a failure says before it says what's wrong */
  private final String message;

  private Truth(String message) {
    this.message = message;
  }

  public static Truth assertWithMessage(String message) {
    return new Truth(message);
  }

  public static Subject assertThat(Object actual) {
    return new Truth("").that(actual);
  }

  public Subject that(Object actual) {
    return new Subject(message, actual);
  }

  /** A value to look at */
  public static final class Subject {
    private final String message;
    private final Object actual;

    private Subject(String message, Object actual) {
      this.message = message;
      this.actual = actual;
    }

    public void isEqualTo(Object expected) {
      assertEquals(message, expected, actual);
    }

    public void isAtLeast(double least) {
      assertTrue(message + " " + actual + " is less than " + least, ((Number) actual).doubleValue() >= least);
    }

    public void isAtMost(double most) {
      assertTrue(message + " " + actual + " is more than " + most, ((Number) actual).doubleValue() <= most);
    }
  }
}
