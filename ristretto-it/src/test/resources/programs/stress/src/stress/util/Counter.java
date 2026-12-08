package stress.util;

public class Counter {
  private int n;

  public synchronized void inc() {
    n++;
  }

  public synchronized int get() {
    return n;
  }
}
