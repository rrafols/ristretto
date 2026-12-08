package stress.shapes;

public class Polygon implements Area {
  private final int sides;
  private final double radius;

  public Polygon(int sides, double radius) {
    this.sides = sides;
    this.radius = radius;
  }

  @Override
  public double area() {
    return Area.round(0.5 * sides * radius * radius * Math.sin(2 * Math.PI / sides));
  }

  @Override
  public String name() {
    return sides + "-gon";
  }
}
