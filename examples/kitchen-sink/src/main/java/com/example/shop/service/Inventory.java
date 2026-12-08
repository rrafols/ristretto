package com.example.shop.service;

import com.example.shop.model.Item;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

public class Inventory {
  private final List<Item> items = new ArrayList<>();

  public void add(Item item) {
    items.add(item);
  }

  public Optional<Item> find(String name) {
    return items.stream().filter(i -> i.name().equals(name)).findFirst();
  }

  public List<Item> all() {
    return Collections.unmodifiableList(items);
  }

  public int totalStock() {
    int total = 0;
    for (Item item : items) {
      total += item.getStock();
    }
    return total;
  }

  /** Unused: removed. */
  public void clear() {
    items.clear();
  }
}
