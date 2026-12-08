package stress.util;

public class Box<T extends Comparable<T>> implements Comparable<Box<T>> {
  private final T value;

  public Box(T value) {
    this.value = value;
  }

  public T get() {
    return value;
  }

  @Override
  public int compareTo(Box<T> o) {
    return value.compareTo(o.value);
  }
}
