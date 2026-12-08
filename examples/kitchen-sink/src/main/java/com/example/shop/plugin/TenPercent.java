package com.example.shop.plugin;

import com.example.shop.model.Money;

/** Found only through META-INF/services: kept automatically. */
public class TenPercent implements Discount {
  @Override
  public String name() {
    return "ten-percent";
  }

  @Override
  public Money apply(Money amount) {
    return amount.percentOff(10);
  }
}
