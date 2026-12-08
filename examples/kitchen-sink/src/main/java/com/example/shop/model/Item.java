package com.example.shop.model;

public class Item {
  private final String name;
  private final Money price;
  private int stock;
  private String lastAuditor; // write-only: assigned but never read

  public Item(String name, Money price, int stock) {
    this.name = name;
    this.price = price;
    this.stock = stock;
    this.lastAuditor = "system";
  }

  public String name() {
    return name;
  }

  public Money price() {
    return price;
  }

  public int getStock() {
    return stock;
  }

  public void setStock(int stock) {
    this.stock = stock;
    this.lastAuditor = "update";
  }

  /** Never called: removed by shrinking. */
  public String audit() {
    return name + " audited by " + lastAuditor;
  }
}
