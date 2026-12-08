package stress.util;

public enum Op {
  ADD {
    @Override
    public int apply(int a, int b) {
      return a + b;
    }
  },
  MUL {
    @Override
    public int apply(int a, int b) {
      return a * b;
    }
  },
  MOD {
    @Override
    public int apply(int a, int b) {
      return a % b;
    }

    @Override
    public String symbol() {
      return "mod";
    }
  };

  public abstract int apply(int a, int b);

  public String symbol() {
    return name().substring(0, 1);
  }
}
