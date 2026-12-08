package com.example.shop.model;

public enum Status {
  NEW(false),
  PAID(false),
  SHIPPED(true),
  CANCELLED(true);

  private final boolean terminal;

  Status(boolean terminal) {
    this.terminal = terminal;
  }

  public boolean isFinal() {
    return terminal;
  }
}
