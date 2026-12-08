package stress.shapes;

public interface Area {
  double area();

  default String name() {
    return getClass().getSimpleName().toLowerCase();
  }

  default String describe() {
    return name() + (area() > 4 ? " (large)" : " (small)");
  }

  static double round(double v) {
    return Math.round(v * 1000) / 1000.0;
  }
}
