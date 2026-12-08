package com.example.shop;

import com.example.shop.model.Item;
import com.example.shop.model.Money;
import com.example.shop.model.Order;
import com.example.shop.model.Shape;
import com.example.shop.model.Status;
import com.example.shop.plugin.Discount;
import com.example.shop.service.Inventory;
import com.example.shop.service.OrderService;
import com.example.shop.util.Log;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.ServiceLoader;
import java.util.function.Function;

/** A small program that touches many Java features; its output must not change after optimization. */
public class Main {
  static final boolean DEBUG = false;

  public static void main(String[] args) throws Exception {
    Log.debug("starting"); // removed: assumed side-effect free in the example config
    Inventory inventory = new Inventory();
    inventory.add(new Item("coffee", Money.of(450), 3));
    inventory.add(new Item("milk", Money.of(120), 10));
    inventory.add(new Item("sugar", Money.of(80), 0));

    OrderService service = new OrderService(inventory);
    Order order = service.order("coffee", 2);
    System.out.println("order " + order.id() + " " + order.status() + " total=" + order.total());
    Order failed = service.order("sugar", 1);
    System.out.println("order " + failed.id() + " " + failed.status());

    // Enums: values(), valueOf(), switch
    for (Status s : Status.values()) {
      System.out.println(s + " final=" + s.isFinal() + " label=" + describe(s));
    }
    System.out.println(Status.valueOf("PAID").ordinal());

    // Sealed interfaces and records with pattern matching
    List<Shape> shapes = List.of(new Shape.Circle(1), new Shape.Square(2), new Shape.Rect(2, 3));
    double area = 0;
    for (Shape shape : shapes) {
      area += switch (shape) {
        case Shape.Circle c -> Math.PI * c.r() * c.r();
        case Shape.Square sq -> sq.side() * sq.side();
        case Shape.Rect r -> r.w() * r.h();
      };
    }
    System.out.printf("area=%.3f%n", area);
    System.out.println(shapes.get(2)); // record toString uses component names

    // Lambdas, method references, streams
    Function<Item, String> name = Item::name;
    List<Item> items = new ArrayList<>(inventory.all());
    items.sort(Comparator.comparing(Item::price).thenComparing(name));
    items.forEach(i -> System.out.println(" - " + name.apply(i) + " @ " + i.price()));

    // ServiceLoader (META-INF/services)
    for (Discount d : ServiceLoader.load(Discount.class)) {
      System.out.println("discount " + d.name() + " -> " + d.apply(Money.of(1000)));
    }

    // Reflection with a constant class name
    Class<?> c = Class.forName("com.example.shop.plugin.Greeter");
    Object greeter = c.getDeclaredConstructor().newInstance();
    System.out.println(greeter);

    // Serialization round trip
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
      out.writeObject(order);
    }
    try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      Order copy = (Order) in.readObject();
      System.out.println("deserialized " + copy.id() + " " + copy.total());
    }

    // Anonymous and inner classes
    Runnable r = new Runnable() {
      @Override
      public void run() {
        System.out.println("anonymous runs, stock=" + inventory.totalStock());
      }
    };
    r.run();
    Counter counter = new Main().new Counter();
    counter.inc();
    counter.inc();
    System.out.println("counter=" + counter.value());

    if (DEBUG) {
      System.out.println("debug build"); // dead code: constant condition
    }
    System.out.println("checksum=" + checksum(args.length));
  }

  static String describe(Status s) {
    return switch (s) {
      case NEW -> "fresh";
      case PAID -> "paid";
      case SHIPPED -> "on its way";
      case CANCELLED -> "cancelled";
    };
  }

  static int checksum(int seed) {
    int x = seed + 7;
    int y = x * 1;      // peephole: multiply by one
    int z = y + 0;      // peephole: add zero
    return square(z) + Util2.twice(z);
  }

  private static int square(int v) {
    return v * v;
  }

  class Counter {
    private int value;

    void inc() {
      value++;
    }

    int value() {
      return value;
    }
  }

  static final class Util2 {
    static int twice(int v) {
      return v + v;
    }
  }
}
