class Matrix {
  static double[][] matrix(int n, int seed) {
    double[][] result = new double[n][n];
    for (int i = 0; i < n; i++)
      for (int j = 0; j < n; j++) result[i][j] = (i * seed + j) % 10;
    return result;
  }

  static double[][] multiply(double[][] a, double[][] b) {
    int n = a.length;
    double[][] result = new double[n][n];
    for (int i = 0; i < n; i++)
      for (int k = 0; k < n; k++)
        for (int j = 0; j < n; j++) result[i][j] += a[i][k] * b[k][j];
    return result;
  }

  static double trace(double[][] a) {
    double sum = 0;
    for (int i = 0; i < a.length; i++) sum += a[i][i];
    return sum;
  }

  static double round() {
    double[][] a = matrix(250, 3);
    return trace(multiply(a, matrix(250, 7)));
  }

  public static void main(String[] args) { Rounds.run(40, Matrix::round); }
}
