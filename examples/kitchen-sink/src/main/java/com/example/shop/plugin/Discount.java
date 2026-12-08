package com.example.shop.plugin;

import com.example.shop.model.Money;

public interface Discount {
  String name();

  Money apply(Money amount);
}
