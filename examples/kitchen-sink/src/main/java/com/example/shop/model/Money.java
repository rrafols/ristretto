package com.example.shop.model;

import java.io.Serializable;

/** Amount in cents. */
public record Money(long cents) implements Serializable, Comparable<Money> {
  public static Money of(long cents) {
    return new Money(cents);
  }

  public Money times(int n) {
    return new Money(cents * n);
  }

  public Money percentOff(int percent) {
    return new Money(cents - cents * percent / 100);
  }

  @Override
  public int compareTo(Money o) {
    return Long.compare(cents, o.cents);
  }

  @Override
  public String toString() {
    return String.format("%d.%02d", cents / 100, cents % 100);
  }
}
