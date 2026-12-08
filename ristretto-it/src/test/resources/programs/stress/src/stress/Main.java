package stress;

import stress.anno.Describe;
import stress.shapes.Area;
import stress.shapes.Circle;
import stress.shapes.Polygon;
import stress.shapes.Square;
import stress.util.Box;
import stress.util.Counter;
import stress.util.Init;
import stress.util.MathUtil;
import stress.util.Op;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntBinaryOperator;

/** Exercises semantics an optimizer can easily break. Output must stay identical. */
public class Main {
  private int secret = 42;

  public static void main(String[] args) throws Exception {
    // Virtual dispatch through abstract class and interface.
    List<Area> shapes = List.of(new Circle(1.5), new Square(2), new Polygon(5, 1));
    for (Area a : shapes) {
      System.out.printf("%s %.4f %s%n", a.name(), a.area(), a.describe());
    }
    // Generic bridge methods.
    Box<String> box = new Box<>("hello");
    Comparable<Box<String>> cmp = box;
    System.out.println(cmp.compareTo(new Box<>("world")) < 0);
    // Enum with constant-specific bodies.
    for (Op op : Op.values()) {
      System.out.println(op + " " + op.apply(7, 3) + " " + op.symbol());
    }
    // Static initialization order is observable.
    System.out.println("before init");
    System.out.println("value " + Init.value());
    System.out.println("after init " + Init.LOG);
    // Exceptions and finally.
    System.out.println(divide(10, 2) + " " + divide(1, 0));
    // String switch and varargs.
    System.out.println(kind("apple") + kind("kiwi") + kind("other") + " " + MathUtil.sum(1, 2, 3, 4));
    // Long and double arithmetic, shifts, overflow.
    long big = Long.MAX_VALUE;
    System.out.println((big + 1) + " " + (big >>> 3) + " " + (-17 >> 2) + " " + (-17 >>> 28)
        + " " + (Integer.MIN_VALUE / -1) + " " + (7 % -3) + " " + (0.1 + 0.2) + " " + (1.0 / 0));
    System.out.println(MathUtil.clamp(15, 0, 10) + " " + MathUtil.clamp(-3, 0, 10) + " " + MathUtil.fib(20));
    // Labeled loops.
    System.out.println(findPair(new int[] {3, 8, 1, 9, 4}, 13));
    // Runtime-visible annotations read by reflection.
    Describe d = Circle.class.getAnnotation(Describe.class);
    System.out.println("annotation " + (d == null ? "missing" : d.value()));
    // Synchronized and private access between nestmates.
    Counter c = new Counter();
    Thread t1 = new Thread(() -> { for (int i = 0; i < 10000; i++) c.inc(); });
    Thread t2 = new Thread(() -> { for (int i = 0; i < 10000; i++) c.inc(); });
    t1.start(); t2.start(); t1.join(); t2.join();
    System.out.println("count " + c.get());
    Main m = new Main();
    System.out.println(m.new Peek().look());
    // Lambdas capturing and method references to static methods.
    IntBinaryOperator max = Math::max;
    int base = args.length + 5;
    IntBinaryOperator add = (a, b) -> a + b + base;
    System.out.println(max.applyAsInt(3, 9) + " " + add.applyAsInt(1, 2));
    // Arrays, instanceof patterns, null handling.
    Object[] things = {1, "two", 3.0, null, new int[] {1, 2}, List.of()};
    List<String> seen = new ArrayList<>();
    for (Object o : things) {
      seen.add(classify(o));
    }
    System.out.println(seen);
    // Exception from an inlined call keeps its type and message.
    try {
      MathUtil.requirePositive(-1);
    } catch (IllegalArgumentException e) {
      System.out.println("caught " + e.getMessage());
    }
    // Null receiver of an inlinable method still throws NPE.
    try {
      Box<String> none = args.length > 100 ? box : null;
      System.out.println(none.get());
    } catch (NullPointerException e) {
      System.out.println("npe");
    }
    System.out.println(Integer.toHexString(MathUtil.hash("ristretto")));
  }

  static int divide(int a, int b) {
    int result = -1;
    try {
      result = a / b;
    } catch (ArithmeticException e) {
      result = Integer.MIN_VALUE;
    } finally {
      result += 1;
    }
    return result;
  }

  static String kind(String s) {
    switch (s) {
      case "apple":
      case "pear":
        return "F";
      case "kiwi":
        return "K";
      default:
        return "?";
    }
  }

  static String findPair(int[] xs, int target) {
    outer:
    for (int i = 0; i < xs.length; i++) {
      for (int j = i + 1; j < xs.length; j++) {
        if (xs[i] + xs[j] == target) {
          return i + "," + j;
        }
        if (xs[j] < 0) {
          continue outer;
        }
      }
    }
    return "none";
  }

  static String classify(Object o) {
    if (o instanceof Integer i && i > 0) {
      return "pos-int";
    } else if (o instanceof String s) {
      return "str:" + s.length();
    } else if (o instanceof int[] arr) {
      return "ints:" + arr.length;
    } else if (o == null) {
      return "null";
    }
    return o.getClass().getSimpleName().isEmpty() ? "anon" : "other";
  }

  class Peek {
    int look() {
      return secret + 1;
    }
  }
}
