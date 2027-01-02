package jez

import jez.lower.BuildMode

/** `SparseMatrix` of `jez.math.tensor`, compared with the same calculations on a `Tensor`. */
class SparseMatrixSuite extends ProgramChecks:

  private def program(body: String): String =
    s"import jez.math.tensor.*\nimport jez.random.Random\nfn main(): Unit = {\n${body.stripMargin}\n}"

  testProgram(
    "make and read",
    program("""vl a = SparseMatrix.from(3, 4, List((2, 1, 5.0), (0, 3, 1.0), (0, 0, 2.0), (2, 1, 1.0), (1, 1, 3.0), (1, 1, -3.0)))
      |print("$a ${a.count} ${a.at(2, 1)} ${a.at(-1, 0)} ${a.row(0)} ${a.row(-2)}")
      |print(a.entries)
      |print("${a.transposed} ${a.filter((r, c, x) => r == c)} ${a.map(x => x - 2.0)}")
      |print("${a.rowSums} ${a.columnSums} ${a.diagonal}")
      |print("${SparseMatrix.from(0, 0, List[(Int, Int, Int)]())} ${SparseMatrix.identity[Int](12)}")""")
  )(
    "SparseMatrix 3 x 4((0, 0) -> 2.0, (0, 3) -> 1.0, (2, 1) -> 6.0) 3 6.0 0.0 Vector((0, 2.0), (3, 1.0)) Vector()",
    "Vector((0, 0, 2.0), (0, 3, 1.0), (2, 1, 6.0))",
    "SparseMatrix 4 x 3((0, 0) -> 2.0, (1, 2) -> 6.0, (3, 0) -> 1.0) SparseMatrix 3 x 4((0, 0) -> 2.0) SparseMatrix 3 x 4((0, 3) -> -1.0, (2, 1) -> 4.0)",
    "Tensor(3.0, 0.0, 6.0) Tensor(2.0, 6.0, 0.0, 1.0) Tensor(2.0, 0.0, 0.0)",
    "SparseMatrix 0 x 0() SparseMatrix 12 x 12(" + (0 until 10).map(i => s"($i, $i) -> 1").mkString(", ") + ", ... 2 more)"
  )

  testProgram(
    "random matrices give the same as a Tensor",
    program("""vl random = Random(9L)
      |mt wrong = 0
      |fn made(rows: Int, columns: Int): SparseMatrix[Int] =
      |  SparseMatrix.from(rows, columns, Array.fill(random.int(0 to 30), (random.int(0 until rows), random.int(0 until columns), random.int(-2 to 2))))
      |for (round : 0 until 300) {
      |  vl rows = random.int(1 to 8)
      |  vl columns = random.int(1 to 8)
      |  vl a = made(rows, columns)
      |  vl b = made(rows, columns)
      |  vl c = made(columns, random.int(1 to 8))
      |  vl x = a.toTensor
      |  vl y = b.toTensor
      |  if (SparseMatrix.fromTensor(x) != a || a.transposed.toTensor != x.transposed || a.transposed.transposed != a) wrong += 1
      |  if ((a + b).toTensor != x + y || (a - b).toTensor != x - y || (a * b).toTensor != x * y || (a - a).count != 0) wrong += 1
      |  vl p = a.matmulSparse(c)
      |  if (p.toTensor != x.matmul(c.toTensor) || SparseMatrix.fromTensor(p.toTensor) != p || a.matmul(c.toTensor) != p.toTensor) wrong += 1
      |  if (a.matmul(c.toTensor[:, 0]) != x.matmul(c.toTensor[:, 0])) wrong += 1
      |  if (a.rowSums != x.along(1).sum || a.columnSums != x.along(0).sum || a.diagonal != x.diagonal) wrong += 1
      |}
      |print(wrong)""")
  )("0")

  testProgram(
    "solve",
    program("""vl n = 1000
      |vl sides = (0 until n - 1).flatMap(i => List((i, i + 1, -1.0), (i + 1, i, -1.0)))
      |vl line = SparseMatrix.from(n, n, sides) + SparseMatrix.identity[Double](n).scaled(2.0)
      |vl right = Tensor.ones[Double](n)
      |print(line.solvePositive(right).map(x => line.matmul(x).isClose(right, 1e-6)))
      |print("${line.solvePositive(right, steps = Some(3))} ${line.scaled(-1.0).solvePositive(right)}")
      |print(SparseMatrix.identity[Float](2).solvePositive(Tensor(0.0f, 0.0f)))""")
  )("Some(true)", "None None", "Some(Tensor(0.0, 0.0))")

  test("sizes and places that don't fit") {
    def failing(body: String, message: String): Unit =
      val outcome = run(program(body), BuildMode.Development)
      assertEquals(outcome.status, 1)
      assert(outcome.errors.contains(message), outcome.errors)
    failing("SparseMatrix.from(2, 2, List((0, 2, 1.0)))", "there is no place (0, 2) in a SparseMatrix with the size 2 x 2")
    failing("print(SparseMatrix.identity[Int](2) + SparseMatrix.identity[Int](3))", "these matrices have different sizes: 2 x 2 and 3 x 3")
    failing("print(SparseMatrix.identity[Int](2).matmul(Tensor(1, 2, 3)))", "but got 2 x 2 and 3")
    failing("print(SparseMatrix.identity[Int](2).at(2, 0))", "there is no element 2 on axis 0, because its length is 2")
  }
