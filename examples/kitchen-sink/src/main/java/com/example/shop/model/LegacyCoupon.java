package com.example.shop.model;

/** Unused class: the shrinker removes it and the report says so. */
public class LegacyCoupon {
  private final String code;

  public LegacyCoupon(String code) {
    this.code = code;
  }

  public boolean valid() {
    return code != null && code.startsWith("OLD-");
  }
}
