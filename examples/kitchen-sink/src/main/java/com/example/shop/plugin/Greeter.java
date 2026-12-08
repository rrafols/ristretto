package com.example.shop.plugin;

/** Loaded with Class.forName("..."): a constant string, so it is kept automatically. */
public class Greeter {
  @Override
  public String toString() {
    return "hello from " + getClass().getSimpleName();
  }
}
