package com.example.shop.service;

import com.example.shop.model.Item;
import com.example.shop.model.Money;
import com.example.shop.model.Order;
import com.example.shop.model.Status;

public class OrderService {
  private final Inventory inventory;
  private int nextId = 100;

  public OrderService(Inventory inventory) {
    this.inventory = inventory;
  }

  public Order order(String name, int quantity) {
    Item item = inventory.find(name).orElseThrow();
    int id = nextId++;
    if (item.getStock() < quantity) {
      return new Order(id, Money.of(0), Status.CANCELLED);
    }
    item.setStock(item.getStock() - quantity);
    Order order = new Order(id, item.price().times(quantity), Status.NEW);
    order.status(Status.PAID);
    return order;
  }
}
