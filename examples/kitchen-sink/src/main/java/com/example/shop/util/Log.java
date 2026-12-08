package com.example.shop.util;

public final class Log {
  private Log() {}

  /** Calls to this are removed by -assumenosideeffects in the example config. */
  public static void debug(String message) {
    if (Boolean.getBoolean("shop.debug")) {
      System.err.println("[debug] " + message);
    }
  }
}
