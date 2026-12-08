package stress.shapes;

public class Square extends Shape {
  protected final String label = "square"; // shadows Shape.label
  private final double side;

  public Square(double side) {
    this.side = side;
  }

  @Override
  public double area() {
    return side * side;
  }

  @Override
  public String describe() {
    return label + "/" + super.describe();
  }
}
