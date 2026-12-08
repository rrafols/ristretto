package stress.shapes;

public abstract class Shape implements Area {
  protected final String label = "shape";

  @Override
  public String describe() {
    return label + ":" + Area.super.describe();
  }
}
