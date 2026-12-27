package org.webrtc;

import kotlin.enums.EnumEntries;
import kotlin.enums.EnumEntriesKt;

/** By what the sides of a picture can be divided, as Stream's version of Google's library has it; does nothing here, as the web view sends every size */
public enum ResolutionAdjustment {
  NONE(1),
  MULTIPLE_OF_2(2),
  MULTIPLE_OF_4(4),
  MULTIPLE_OF_8(8),
  MULTIPLE_OF_16(16);

  /** See {@link #getValue} */
  private final int value;

  /** The one for {@code value} */
  ResolutionAdjustment(int value) {
    this.value = value;
  }

  /** The number that the sides can be divided by */
  public int getValue() {
    return value;
  }

  /** All of them, as Kotlin has it */
  public static EnumEntries<ResolutionAdjustment> getEntries() {
    return EnumEntriesKt.enumEntries(values());
  }
}
