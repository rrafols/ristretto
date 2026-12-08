package com.example.shop.model;

import java.io.Serial;
import java.io.Serializable;

public class Order implements Serializable {
  @Serial private static final long serialVersionUID = 1L;

  private final int id;
  private final Money total;
  private Status status;

  public Order(int id, Money total, Status status) {
    this.id = id;
    this.total = total;
    this.status = status;
  }

  public int id() {
    return id;
  }

  public Money total() {
    return total;
  }

  public Status status() {
    return status;
  }

  public void status(Status status) {
    this.status = status;
  }
}
