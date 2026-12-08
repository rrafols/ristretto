package stress.shapes;

import stress.anno.Describe;

@Describe("round thing")
public final class Circle extends Shape {
  private final double r;

  public Circle(double r) {
    this.r = r;
  }

  @Override
  public double area() {
    return Area.round(Math.PI * r * r);
  }
}
