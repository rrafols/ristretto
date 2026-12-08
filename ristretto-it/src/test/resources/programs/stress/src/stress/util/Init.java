package stress.util;

public final class Init {
  public static final StringBuilder LOG = new StringBuilder();

  static {
    System.out.println("Init.<clinit> runs");
    LOG.append("initialized");
  }

  private Init() {}

  public static int value() {
    return 7;
  }
}
