package com.example.hot;

final class Matrix {
  private Matrix() {}

  static long multiplyTrace(int n, int seed) {
    double[][] a = fill(n, seed);
    double[][] b = fill(n, seed + 1);
    double trace = 0;
    for (int i = 0; i < n; i++) {
      for (int j = 0; j < n; j++) {
        double sum = 0;
        for (int k = 0; k < n; k++) {
          sum += a[i][k] * b[k][j];
        }
        if (i == j) {
          trace += sum;
        }
      }
    }
    return (long) trace;
  }

  private static double[][] fill(int n, int seed) {
    double[][] m = new double[n][n];
    for (int i = 0; i < n; i++) {
      for (int j = 0; j < n; j++) {
        m[i][j] = ((i * 31 + j * 17 + seed) % 11) / 10.0;
      }
    }
    return m;
  }
}
