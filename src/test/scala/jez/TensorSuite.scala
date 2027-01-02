package jez

/** Checks `jez.math.tensor`, and the operators and indexes that the compiler has for it. */
class TensorSuite extends ProgramChecks:

  testProgram("numbers with several axes", """import jez.math.tensor.*
    |fn main(): Unit = {
    |  vl a = Tensor(1.0, 2.0, 3.0, 4.0, 5.0, 6.0).reshaped(2, 3)
    |  print(a)
    |  print("${a[1, 2]} ${a[-1, 0]} ${a.at(Vector(0, 1))} ${a.shape} ${a.axes} ${a.size}")
    |  print("${a[0, :]} ${a[:, 1]}")
    |}""".stripMargin)("Tensor 2 x 3", "1.0  2.0  3.0", "4.0  5.0  6.0", "6.0 4.0 2.0 Vector(2, 3) 2 6", "Tensor(1.0, 2.0, 3.0) Tensor(2.0, 5.0)")

  testProgram("parts and shapes", """import jez.math.tensor.*
    |fn main(): Unit = {
    |  vl a = Tensor.from(0 until 24).reshaped(2, 3, -1)
    |  print("${a[1, 2, 3]} ${a[1, 1:, ::2].toVector} ${a[:, 0, 0]} ${a[0, ::-1, 1]} ${a[1:].shape} ${a[0, :, :].shape}")
    |  print("${a.transposed.shape} ${a.transposed[3, 2, 1]} ${a.ordered(1, 0, 2)[2, 1, 3]} ${a.transposed.transposed == a}")
    |  print("${a.take(1, Vector(2, 0, 2)).shape} ${a.take(-1, Vector(3))[:, :, 0].toVector}")
    |  print("${a.expanded(0).shape} ${a.expanded(-1).shape} ${a.expanded(1).squeezed == a} ${a.flattened == Tensor.from(0 until 24)}")
    |  vl v = Tensor(1, 2, 3, 4)
    |  print("${v.flipped(0)} ${v.rolled(0, 1)} ${v.rolled(0, -5)} ${v[1:3]} ${v[-1]}")
    |  print("${Tensor(1, 2).expanded(1).stretched(2, 3).toVector} ${v.updated(Vector(1), 9)} $v")
    |  print(Tensor.joined(Vector(v.reshaped(2, 2), v.reshaped(2, 2) * 10), 1))
    |  print("${Tensor.stacked(Vector(v, v)).shape} ${Tensor.stacked(Vector(v, v), 1).toVector} ${Tensor.joined(Vector(v, v[:1]))}")
    |  print("${Tensor.identity[Int](2).toVector} ${Tensor.zeros[Int](2)} ${Tensor.ones[Double](2)} ${Tensor.filled(7, 1, 2).shape} ${Tensor.spaced(0, 1, 5)}")
    |  print(Tensor.rows(Vector(Vector(1, 2), Vector(3, 4))) == v.reshaped(2, 2))
    |  print("${Tensor[Int]()} ${Tensor.zeros[Int](0, 3).along(0).sum} ${Tensor.zeros[Int](2, 0).transposed.shape}")
    |}""".stripMargin)(
    "23 Vector(16, 18, 20, 22) Tensor(0, 12) Tensor(9, 5, 1) Vector(1, 3, 4) Vector(3, 4)", "Vector(4, 3, 2) 23 23 true",
    "Vector(2, 3, 4) Vector(3, 7, 11, 15, 19, 23)", "Vector(1, 2, 3, 4) Vector(2, 3, 4, 1) true true",
    "Tensor(4, 3, 2, 1) Tensor(4, 1, 2, 3) Tensor(2, 3, 4, 1) Tensor(2, 3) 4", "Vector(1, 1, 1, 2, 2, 2) Tensor(1, 9, 3, 4) Tensor(1, 2, 3, 4)",
    "Tensor 2 x 4", " 1   2  10  20", " 3   4  30  40", "Vector(2, 4) Vector(1, 1, 2, 2, 3, 3, 4, 4) Tensor(1, 2, 3, 4, 1)",
    "Vector(1, 0, 0, 1) Tensor(0, 0) Tensor(1.0, 1.0) Vector(1, 2) Tensor(0.0, 0.25, 0.5, 0.75, 1.0)", "true", "Tensor() Tensor(0, 0, 0) Vector(0, 2)")

  testProgram("calculations with tensors", """import jez.math.tensor.*
    |fn main(): Unit = {
    |  vl a = Tensor(1.0, 2.0, 3.0, 4.0).reshaped(2, 2)
    |  vl row = Tensor(10.0, 20.0)
    |  print("${(a + row).toVector} ${(row.expanded(1) + a).toVector} ${(row.expanded(1) + row).toVector}")
    |  print("${(a * 2).toVector} ${(2 * a - 1).toVector} ${(1 / a).toVector} ${(-a).toVector}")
    |  vl factor = 3.0
    |  print("${(factor - a).toVector} ${(Tensor(7, 8) % 4)} ${Tensor(7, 8) / 2} ${Tensor(1L, 2L) * 2}")
    |  print("${a > 2} ${(2 < a).count} ${(a >= a).all} ${(a < 1).any} ${a == a * 1} ${a.equals(a * a).indexes}")
    |  print("${a.filter(a > 1.5)} ${(a > 2).choose(a, -a).toVector} ${(a > 2).toNumbers.sum} ${(a > 1).both(a < 4).count} ${(a > 3).either(a < 2).inverted.count}")
    |  print("${a.sum} ${a.product} ${a.mean} ${a.min} ${a.max} ${a.variance()} ${a.variance(sample = true)} ${a.deviation()} ${a.median} ${a.quantile(0.25)}")
    |  print("${a.along(0).sum} ${a.along(1).sum} ${a.along(-1).mean} ${a.along(0).max} ${a.along(1).min} ${a.along(0).product} ${a.along(1).variance()} ${a.along(0).median}")
    |  print("${a.maxIndexes} ${a.minIndexes} ${Tensor(3, 9, 9, 1).along(0).maxIndex} ${Tensor(3, 1, 4, 1, 5, 9).reshaped(2, 3).along(1).minIndex}")
    |  print("${a.along(0).runningSum.toVector} ${Tensor(1, 4, 9, 16).along(0).differences} ${Tensor(3, 1, 2, 9, 8, 7).reshaped(2, 3).along(1).sorted.toVector}")
    |  print("${a.sqrt.pow(2).isClose(a)} ${a.exp.log.isClose(a)} ${Tensor(3.0, 4.0).norm} ${a.map(_.toInt).sum} ${Tensor(-1, 2).abs} ${Tensor(1, 5, 9).clamped(2, 6)}")
    |  print("${Tensor(1, 5).larger(Tensor(3, 4))} ${Tensor(1, 5).smaller(Tensor(3, 4))} ${Tensor(1, 2).zip(Tensor(3, 4), (x, y) => x * 10 + y)}")
    |  print("${Tensor(1.0f, 2.0f) * 0.5} ${Tensor(0.0, 0.0) / 0.0}")
    |}""".stripMargin)(
    "Vector(11.0, 22.0, 13.0, 24.0) Vector(11.0, 12.0, 23.0, 24.0) Vector(20.0, 30.0, 30.0, 40.0)",
    "Vector(2.0, 4.0, 6.0, 8.0) Vector(1.0, 3.0, 5.0, 7.0) Vector(1.0, 0.5, 0.3333333333333333, 0.25) Vector(-1.0, -2.0, -3.0, -4.0)",
    "Vector(2.0, 1.0, 0.0, -1.0) Tensor(3, 0) Tensor(3, 4) Tensor(2, 4)",
    "Mask 2 x 2 with 2 of 4 2 true false true Vector(Vector(0, 0))",
    "Tensor(2.0, 3.0, 4.0) Vector(-1.0, -2.0, 3.0, 4.0) 2 2 2",
    "10.0 24.0 2.5 1.0 4.0 1.25 1.6666666666666667 1.118033988749895 2.5 1.75",
    "Tensor(4.0, 6.0) Tensor(3.0, 7.0) Tensor(1.5, 3.5) Tensor(3.0, 4.0) Tensor(1.0, 3.0) Tensor(3.0, 8.0) Tensor(0.25, 0.25) Tensor(2.0, 3.0)",
    "Vector(1, 1) Vector(0, 0) Tensor of one number: 1 Tensor(1, 0)",
    "Vector(1.0, 2.0, 4.0, 6.0) Tensor(3, 5, 7) Vector(1, 2, 3, 7, 8, 9)",
    "true true 5.0 10 Tensor(1, 2) Tensor(2, 5, 6)", "Tensor(3, 5) Tensor(1, 4) Tensor(13, 24)", "Tensor(0.5, 1.0) Tensor(NaN, NaN)")

  testProgram("products of matrices", """import jez.math.tensor.*
    |import jez.random.Random
    |fn main(): Unit = {
    |  vl a = Tensor(1, 2, 3, 4, 5, 6).reshaped(2, 3)
    |  print("${a.matmul(a.transposed).toVector} ${a.matmul(Tensor(1, 0, 2))} ${Tensor(1, 2).matmul(a)} ${Tensor(1, 2).dot(Tensor(3, 4))}")
    |  vl several = Tensor.from(0 until 12).reshaped(2, 2, 3)
    |  print("${several.matmul(a.transposed).shape} ${several.matmul(a.transposed)[1, :, :] == several[1, :, :].matmul(a.transposed)} ${several.matmul(Tensor(1, 1, 1)).toVector}")
    |  print("${Tensor(1, 2).outer(Tensor(3, 4, 5)).toVector} ${a.diagonal} ${a.trace}")
    |  vl random = Random(5L)
    |  for ((rows, middle, columns) : Vector((130, 70, 1100), (1, 300, 7), (67, 129, 131))) {
    |    vl x = Tensor.normal(random, rows, middle)
    |    vl y = Tensor.normal(random, middle, columns)
    |    vl columnsOfY = y.transposed
    |    vl expected = Tensor.rows((0 until rows).map(i => columnsOfY.matmul(x[i, :]).toVector).toVector)
    |    print(x.matmul(y).isClose(expected))
    |  }
    |  print(Tensor.zeros[Double](2, 0).matmul(Tensor.zeros[Double](0, 2)).toVector)
    |}""".stripMargin)(
    "Vector(14, 32, 32, 77) Tensor(7, 16) Tensor(9, 12, 15) 11", "Vector(2, 2, 2) true Vector(3, 12, 21, 30)", "Vector(3, 4, 5, 6, 8, 10) Tensor(1, 5) 6",
    "true", "true", "true", "Vector(0.0, 0.0, 0.0, 0.0)")

  testProgram("linear algebra", """import jez.math.{abs, sqrt}
    |import jez.math.tensor.*
    |import jez.random.Random
    |fn main(): Unit = {
    |  vl a = Tensor(3.0, 1.0, 1.0, 2.0).reshaped(2, 2)
    |  print("${a.solve(Tensor(9.0, 8.0)).isClose(Tensor(2.0, 3.0))} ${abs(a.determinant - 5) < 1e-12} ${a.inverse.matmul(a).isClose(Tensor.identity(2))} ${Tensor(1.0, 2.0, 2.0, 4.0).reshaped(2, 2).determinant}")
    |  print("${Tensor(1.0, 2.0, 2.0, 1.0).reshaped(2, 2).cholesky.isEmpty} ${Tensor(1.0, 2.0, 2.0, 4.0).reshaped(2, 2).rank} ${Tensor.zeros[Double](3, 2).rank}")
    |  // A line through points: 'y = 2x + 1'.
    |  vl x = Tensor(0.0, 1.0, 2.0, 3.0)
    |  print(Tensor.stacked(Vector(x, Tensor.ones(4)), 1).leastSquares(x * 2 + 1).isClose(Tensor(2.0, 1.0)))
    |  vl random = Random(3L)
    |  mt wrong = Vector[String]()
    |  for (round : 0 until 60) {
    |    vl n = random.int(1 to 9)
    |    vl m = n + random.int(0 to 12)
    |    vl one = Tensor.identity[Double](n)
    |    vl size = if (round % 3 == 0) 1e-200 else if (round % 3 == 1) 1.0 else 1e100
    |    vl tall = Tensor.normal(random, m, n) * size
    |    vl parts = tall.qr
    |    if (!parts.q.matmul(parts.r / size).isClose(tall / size) || !parts.q.transposed.matmul(parts.q).isClose(one)) wrong = wrong.append("qr")
    |    vl plain = tall / size
    |    vl symmetric = plain.transposed.matmul(plain)
    |    vl eigen = symmetric.eigenSymmetric
    |    if (!symmetric.matmul(eigen.vectors).isClose(eigen.vectors * eigen.values) || !eigen.vectors.transposed.matmul(eigen.vectors).isClose(one)) wrong = wrong.append("eigen")
    |    vl low = plain[:, :1].matmul(plain[:1, :])
    |    for (each : Vector(plain, plain.transposed, low)) {
    |      vl s = each.singular
    |      if (!(s.u * s.values).matmul(s.v.transposed).isClose(each) || !s.u.transposed.matmul(s.u).isClose(Tensor.identity(s.values.size)) || !s.v.transposed.matmul(s.v).isClose(Tensor.identity(s.values.size))) wrong = wrong.append("singular")
    |    }
    |    if (low.rank != 1 || plain.rank != n) wrong = wrong.append("rank")
    |    if (m > n && !symmetric.cholesky.exists(l => l.matmul(l.transposed).isClose(symmetric))) wrong = wrong.append("cholesky")
    |  }
    |  print(wrong)
    |}""".stripMargin)("true true true 0.0", "true 1 0", "true", "Vector()")

  testProgram("many numbers are shortened", """import jez.math.tensor.*
    |fn main(): Unit = {
    |  print(Tensor.from(0 until 2000))
    |  print(Tensor.from(0 until 8).reshaped(2, 2, 2))
    |  print(Tensor.from(0 until 2000).reshaped(100, 20))
    |}""".stripMargin)("Tensor(0, 1, 2, ..., 1997, 1998, 1999)", "Tensor 2 x 2 x 2", "0  1", "2  3", "", "4  5", "6  7", "Tensor 100 x 20",
    "   0     1     2   ...    17    18    19", "  20    21    22   ...    37    38    39", "  40    41    42   ...    57    58    59", "...",
    "1940  1941  1942   ...  1957  1958  1959", "1960  1961  1962   ...  1977  1978  1979", "1980  1981  1982   ...  1997  1998  1999")

  testProgram("changing a tensor", """import jez.math.tensor.*
    |fn next(c: MtVector[Int]): Int = { c[0] += 1; c[0] }
    |fn main(): Unit = {
    |  vl m = MtTensor.zeros[Double](3, 4)
    |  m[0, 1] = 5
    |  m[0, 1] += 2.5
    |  m[1, :] = 1
    |  m[:, 0] = Tensor(1.0, 2.0, 3.0)
    |  m[1:, ::-2] += Tensor(10.0, 20.0)
    |  m[2:] *= 2
    |  print(m)
    |  print("${m[0, 1]} ${m[-1, :]} ${m[:2, 1:3].sum} ${m[1:].shape}")
    |  vl t = m.toTensor
    |  m[:] = 0.0
    |  m.change(_ + 1)
    |  print("${m.toTensor.sum} ${t.sum}")
    |  vl v = Tensor(1, 2, 3).toMtTensor
    |  v[0] = 9
    |  v[-1] += 1
    |  vl c = MtVector(0)
    |  v[next(c)] += 100
    |  v[next(c):] += 1000
    |  print("$v ${c[0]}")
    |  vl three = MtTensor.filled(1, 2, 2, 2)
    |  three[1, 0, 1] = 7
    |  three[:, :, 0] -= 1
    |  three.set(Vector(0, 0, 0), 4)
    |  print(three)
    |  vl one = m[1, 1:] - m[0, 0]
    |  print(one)
    |}""".stripMargin)(
    "MtTensor 3 x 4",
    " 1.0   7.5   0.0   0.0",
    " 2.0  21.0   1.0  11.0",
    " 6.0  40.0   0.0  20.0",
    "7.5 Tensor(6.0, 40.0, 0.0, 20.0) 29.5 Vector(2, 4)",
    "12.0 109.5",
    "MtTensor(9, 102, 1004) 2",
    "MtTensor 2 x 2 x 2",
    "4  1",
    "0  1",
    "",
    "0  7",
    "0  1",
    "Tensor(0.0, 0.0, 0.0)")

  testProgram("files of NumPy", """import jez.math.tensor.*
    |fn bytes(text: String): Bytes = Bytes.fromBase64(text).getOrElse("".toBytes)
    |fn main(): Unit = {
    |  fn read(text: String): String = Tensor.fromNpy[Int](bytes(text)) match {
    |    case Ok(t)      => "${t.shape} ${t.toVector}"
    |    case Err(error) => error.message
    |  }
    |  print(read("k05VTVBZAQB2AHsnZGVzY3InOiAnPmkyJywgJ2ZvcnRyYW5fb3JkZXInOiBUcnVlLCAnc2hhcGUnOiAoMiwgMyksIH0gICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoAAQAEAAIABQAD//o="))
    |  print(read("k05VTVBZAgB0AAAAeydkZXNjcic6ICd8dTEnLCAnZm9ydHJhbl9vcmRlcic6IEZhbHNlLCAnc2hhcGUnOiAoMywpLCB9ICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoAyP8="))
    |  print(Tensor.fromNpy[Double](bytes("k05VTVBZAQB2AHsnZGVzY3InOiAnPmY0JywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKCksIH0gICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAo/wAAA")))
    |  print(read("k05VTVBZAQB2AHsnZGVzY3InOiAnfGIxJywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKDIsKSwgfSAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAA=="))
    |  print(read("k05VTVBZAQB2AHsnZGVzY3InOiAnPHU4JywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKDEsKSwgfSAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoAAAAAAAAAgA=="))
    |  print(read("k05VTVBZAQB2AHsnZGVzY3InOiAnPGMxNicsICdmb3J0cmFuX29yZGVyJzogRmFsc2UsICdzaGFwZSc6ICgwLCksIH0gICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAo="))
    |  vl a = Tensor(1.5, 0.1, -0.0, 1e300).reshaped(2, 2)
    |  print("${Tensor.fromNpy[Double](a.toNpy) == Ok(a)} ${a.toNpy.size} ${a.toNpy[10:69].toText}")
    |  print(Tensor.fromNpy[Int](a.toNpy))
    |}""".stripMargin)(
    "Vector(2, 3) Vector(1, 2, 3, 4, 5, -6)",
    "Vector(3) Vector(0, 200, 255)",
    "Ok(Tensor of one number: 1.5)",
    "Vector(2) Vector(1, 0)",
    "9223372036854775808 doesn't fit into the type of the numbers",
    "the numbers have the type <c16, which isn't supported",
    "true 160 Ok({'descr': '<f8', 'fortran_order': False, 'shape': (2, 2), })",
    "Err(BinaryError(these numbers have fractions, so they need a Double or a Float, 10))")

  // The files come from a few lines of Python, which put the header and the numbers together.
  testProgram("the format of NumPy with mistakes in the header", """import jez.math.tensor.*
    |fn read(text: String): String = Tensor.fromNpy[Int](Bytes.fromBase64(text).getOrElse("".toBytes)) match {
    |  case Ok(t)      => "${t.shape} ${t.toVector}"
    |  case Err(error) => "${error.message}, ${error.offset}"
    |}
    |fn show(name: String, text: String): Unit = print("$name: ${read(text)}")
    |fn main(): Unit = {
    |  show("valid", "k05VTVBZAQB2AHsnZGVzY3InOiAnPGk0JywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKDIsIDIpLCB9ICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("column", "k05VTVBZAQB2AHsnZGVzY3InOiAnPGk0JywgJ2ZvcnRyYW5fb3JkZXInOiBUcnVlLCAnc2hhcGUnOiAoMiwgMiksIH0gICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("version 2", "k05VTVBZAgB0AAAAeydkZXNjcic6ICc8aTQnLCAnZm9ydHJhbl9vcmRlcic6IEZhbHNlLCAnc2hhcGUnOiAoMiwgMiksIH0gICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("version 3", "k05VTVBZAwB0AAAAeydkZXNjcic6ICc8aTQnLCAnZm9ydHJhbl9vcmRlcic6IEZhbHNlLCAnc2hhcGUnOiAoMiwgMiksIH0gICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("bad version", "k05VTVBZYwB0AAAAeydkZXNjcic6ICc8aTQnLCAnZm9ydHJhbl9vcmRlcic6IEZhbHNlLCAnc2hhcGUnOiAoMiwgMiksIH0gICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("bad minor", "k05VTVBZAQd2AHsnZGVzY3InOiAnPGk0JywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKDIsIDIpLCB9ICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("bad order mark", "k05VTVBZAQB2AHsnZGVzY3InOiAnP2k0JywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKDIsIDIpLCB9ICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("no order", "k05VTVBZAQB2AHsnZGVzY3InOiAnfGk0JywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKDIsIDIpLCB9ICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("bad order", "k05VTVBZAQB2AHsnZGVzY3InOiAnPGk0JywgJ2ZvcnRyYW5fb3JkZXInOiB3YXQsICdzaGFwZSc6ICgyLCAyKSwgfSAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("order prefix", "k05VTVBZAQB2AHsnZGVzY3InOiAnPGk0JywgJ2ZvcnRyYW5fb3JkZXInOiBUcnVleCwgJ3NoYXBlJzogKDIsIDIpLCB9ICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("twice", "k05VTVBZAQB2AHsnZGVzY3InOiAnPGk0JywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKDIsIDIpLCAnc2hhcGUnOiAoNCwpLCB9ICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("unknown", "k05VTVBZAQB2AHsnZGVzY3InOiAnPGk0JywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKDIsIDIpLCAneCc6ICg0LCksIH0gICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("missing", "k05VTVBZAQB2AHsnZGVzY3InOiAnPGk0JywgJ3NoYXBlJzogKDIsIDIpfSAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("not a tuple", "k05VTVBZAQB2AHsnZGVzY3InOiAnPGk0JywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKDQpLCB9ICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("no comma", "k05VTVBZAQB2AHsnZGVzY3InOiAnPGk0JywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKDIgMiksIH0gICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("negative", "k05VTVBZAQB2AHsnZGVzY3InOiAnPGk0JywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKC0yLCAtMiksIH0gICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("huge", "k05VTVBZAQB2AHsnZGVzY3InOiAnPGk0JywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKDIxNDc0ODM2NDcsIDIxNDc0ODM2NDcpLCB9ICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("short", "k05VTVBZAQB2AHsnZGVzY3InOiAnPGk0JywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKDIsIDIpLCB9ICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAM=")
    |  show("after", "k05VTVBZAQB2AHsnZGVzY3InOiAnPGk0JywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKDIsIDIpLCB9IHggICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("no end", "k05VTVBZAQB2AHsnZGVzY3InOiAnPGk0ICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("empty", "k05VTVBZAQB2AHsnZGVzY3InOiAnPGk0JywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKDAsIDMpLCB9ICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAo=")
    |  show("one", "k05VTVBZAQB2AHsnZGVzY3InOiAnPGk0JywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKCksIH0gICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAA")
    |  show("fields", "k05VTVBZAQB2AHsnZGVzY3InOiBbKCdhJywgJzxpNCcpXSwgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKDIsIDIpLCB9ICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("length", "k05VTVBZAgD/////eydkZXNjcic6ICc8aTQnLCAnZm9ydHJhbl9vcmRlcic6IEZhbHNlLCAnc2hhcGUnOiAoMiwgMiksIH0gICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAoBAAAAAgAAAAMAAAAEAAAA")
    |  show("u1", "k05VTVBZAQB2AHsnZGVzY3InOiAnfHUxJywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKDIsKSwgfSAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAr/AA==")
    |  show("i1", "k05VTVBZAQB2AHsnZGVzY3InOiAnfGkxJywgJ2ZvcnRyYW5fb3JkZXInOiBGYWxzZSwgJ3NoYXBlJzogKDIsKSwgfSAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgIAr/gA==")
    |}""".stripMargin)(
    "valid: Vector(2, 2) Vector(1, 2, 3, 4)",
    "column: Vector(2, 2) Vector(1, 3, 2, 4)",
    "version 2: Vector(2, 2) Vector(1, 2, 3, 4)",
    "version 3: Vector(2, 2) Vector(1, 2, 3, 4)",
    "bad version: the version 99.0 of the format isn't supported, 6",
    "bad minor: the version 1.7 of the format isn't supported, 6",
    "bad order mark: the numbers have the type ?i4, which isn't supported, 10",
    "no order: the numbers have the type |i4, which isn't supported, 10",
    "bad order: 'fortran_order' must be True or False, not 'wat', 47",
    "order prefix: 'fortran_order' must be True or False, not 'Truex', 49",
    "twice: the header has 'shape' twice, 75",
    "unknown: the header has the unknown name 'x', 72",
    "missing: the header needs 'descr', 'fortran_order' and 'shape', 10",
    "not a tuple: a shape with one length needs a ',' after it, 62",
    "no comma: the header needs a ',' here, 63",
    "negative: the shape has a length that can't be read, 61",
    "huge: the shape is too large, 10",
    "short: 4 numbers need 16 bytes, but there are only 9, 128",
    "after: there is something after the header, 70",
    "no end: a text in the header has no end, 128",
    "empty: Vector(0, 3) Vector()",
    "one: Vector() Vector(1)",
    "fields: numbers with several fields aren't supported, 20",
    "length: the header is too long, 8",
    "u1: Vector(2) Vector(255, 0)",
    "i1: Vector(2) Vector(-1, -128)")

  testProgram("moving windows, convolution and einsum", """import jez.math.tensor.*
    |import jez.random.Random
    |fn main(): Unit = {
    |  vl v = Tensor.from(1 to 8)
    |  vl a = Tensor(1, 2, 3, 4, 5, 6).reshaped(2, 3)
    |  print("${v.along(0).windows(3, 2).toVector} ${v.along(0).movingSum(3)} ${v.along(0).movingMean(4)}")
    |  print("${Tensor(3, 1, 4, 1, 5, 9, 2, 6).along(0).movingMax(3)} ${a.along(1).movingMin(2).toVector} ${a.along(0).movingSum(2).toVector}")
    |  vl x = Tensor(1, 2, 3)
    |  vl y = Tensor(0, 1, 5)
    |  print("${x.convolved(y)} ${x.convolved(y, Edges.Same)} ${x.convolved(y, Edges.Inside)}")
    |  vl random = Random(1)
    |  vl long = Tensor.normal(random, 300)
    |  vl short = Tensor.normal(random, 90)
    |  vl plain = long.along(0).windows(90).matmul(short.flipped(0))
    |  print(long.convolved(short, Edges.Inside).isClose(plain, 1e-12))
    |  vl square = a.matmul(a.transposed)
    |  print("${einsum("ij,jk->ik", a, a.transposed) == square} ${einsum("ij->ji", a) == a.transposed} ${einsum("ij->", a).sum}")
    |  print("${einsum("ij,ij->i", a, a)} ${einsum("ii->i", square)} ${einsum("ij,k->j", a, Tensor(1, 10))} ${einsum("i,j", Tensor(1, 2), Tensor(3, 4)).toVector}")
    |  print(einsum("ij,jk,kl->li", a, a.transposed, a) == square.matmul(a).transposed)
    |}""".stripMargin)(
    "Vector(1, 2, 3, 3, 4, 5, 5, 6, 7) Tensor(6, 9, 12, 15, 18, 21) Tensor(2.5, 3.5, 4.5, 5.5, 6.5)",
    "Tensor(4, 4, 5, 9, 9, 9) Vector(1, 2, 4, 5) Vector(5, 7, 9)",
    "Tensor(0, 1, 7, 13, 15) Tensor(1, 7, 13) Tensor(7)",
    "true",
    "true true 21",
    "Tensor(14, 77) Tensor(14, 77) Tensor(55, 77, 99) Vector(3, 4, 6, 8)",
    "true")

  testProgram("complex numbers and waves", """import jez.math.complex.*
    |import jez.math.pi
    |import jez.math.tensor.*
    |import jez.random.Random
    |fn main(): Unit = {
    |  vl z = Complex(1, 2)
    |  print("${z + 1} ${2 * z} ${1 / z} ${z * z} ${-z} ${z == Complex(1, 2)} ${z.conjugate} ${Complex(3, 4).abs}")
    |  print("${Complex(-4).sqrt} ${Complex(3, -4).sqrt} ${Complex(0, 0).exp} ${Complex(1, -0.0)}")
    |  print("${fft(List(Complex(1), Complex(2), Complex(3), Complex(4)))} ${realFft(List(1.0, 2.0, 3.0, 4.0))} ${frequencies(5)}")
    |  vl random = Random(1)
    |  mt isClose = true
    |  for (n : (1 to 40).toVector + Vector(97, 128, 289, 360)) {
    |    vl xs = (0 until n).map(_ => Complex(random.normal(), random.normal())).toVector
    |    vl waves = fft(xs)
    |    for (k : 0 until n) {
    |      mt sum = Complex(0)
    |      for (i : 0 until n) sum += xs[i] * Complex.polar(1, -2 * pi * (i * k % n).toDouble / n.toDouble)
    |      if ((sum - waves[k]).abs > 1e-11) isClose = false
    |    }
    |    vl back = inverseFft(waves)
    |    for (i : 0 until n) if ((back[i] - xs[i]).abs > 1e-13) isClose = false
    |    vl real = Tensor.from(xs.map(_.real))
    |    if (!Tensor.from(inverseRealFft(realFft(real.toVector), n)).isClose(real, 1e-13)) isClose = false
    |  }
    |  print(isClose)
    |  vl image = Tensor.normal(random, 12, 30)
    |  print("${image.fft(0).fft(1).inverseFft(1).inverseFft(0).real.isClose(image)} ${image.realFft().inverseRealFft(30).isClose(image)} ${image.realFft(0).inverseRealFft(12, 0).isClose(image)}")
    |}""".stripMargin)(
    "2.0+2.0i 2.0+4.0i 0.2-0.4i -3.0+4.0i -1.0-2.0i true 1.0-2.0i 5.0",
    "0.0+2.0i 2.0-1.0i 1.0+0.0i 1.0-0.0i",
    "Vector(10.0+0.0i, -2.0+2.0i, -2.0+0.0i, -2.0-2.0i) Vector(10.0+0.0i, -2.0+2.0i, -2.0+0.0i) Vector(0.0, 0.2, 0.4, -0.4, -0.2)",
    "true",
    "true true true")

  testProgram("eigenvalues of any matrix", """import jez.math.tensor.*
    |import jez.random.Random
    |fn main(): Unit = {
    |  print("${Tensor(0.0, 1.0, -1.0, 0.0).reshaped(2, 2).eigen.values} ${Tensor(2.0, 1.0, 0.0, 2.0).reshaped(2, 2).eigen.values}")
    |  vl random = Random(1)
    |  mt worst = 0.0
    |  for (round : 0 until 200) {
    |    vl n = random.int(1 to 12)
    |    vl any = Tensor.normal(random, n, n)
    |    vl m = if (round % 3 == 0) any else if (round % 3 == 1) any.map(x => random.int(-1 to 1).toDouble) else any.map(x => if (random.bool()) 0.0 else x * 1000)
    |    vl found = m.eigen
    |    vl left = ComplexTensor(m, Tensor.zeros(n, n)).matmul(found.vectors)
    |    vl off = (left - found.vectors * ComplexTensor(found.values.real.expanded(0), found.values.imaginary.expanded(0))).abs.max / (m.abs.max + 1e-300)
    |    if (!(off <= worst)) worst = off
    |  }
    |  print(worst < 1e-13)
    |}""".stripMargin)(
    "ComplexTensor(0.0+1.0i, 0.0-1.0i) ComplexTensor(2.0+0.0i, 2.0+0.0i)",
    "true")

  testProgram("places, lines through points, and missing numbers", """import jez.math.polynomial.*
    |import jez.math.round
    |import jez.math.tensor.*
    |fn main(): Unit = {
    |  vl sorted = Tensor(1, 3, 3, 5)
    |  print("${sorted.placesFor(Tensor(0, 3, 4, 9))} ${sorted.placesFor(Tensor(0, 3, 4, 9), after = true)}")
    |  print(interpolated(Tensor(0.0, 1.5, 2.0, 9.0), Tensor(1.0, 2.0, 4.0), Tensor(10.0, 20.0, 0.0)))
    |  vl none = 0.0 / 0.0
    |  vl t = Tensor(1.0, none, 3.0, none, none, 6.0).reshaped(2, 3)
    |  print("${t.withoutNaN} ${t.along(0).withoutNaN.mean} ${t.along(1).withoutNaN.sum} ${t.along(0).withoutNaN.count} ${t.along(1).withoutNaN.median}")
    |  vl p = Polynomial(-6, 11, -6, 1)
    |  print("$p | ${p.at(2)} | ${p.derivative} | ${p * 2 - 1} | ${p.divided(Polynomial(-1, 1))}")
    |  print("${p.roots.map(x => round(x.real))} ${Polynomial(1, 0, 1).roots} ${Polynomial(2, 4).integral(1)}")
    |  vl line = Polynomial.fit(List(1.0, 2.0, 3.0), List(3.0, 5.0, 7.0), 1)
    |  print(Tensor.from(line.coefficients).isClose(Tensor(1.0, 2.0)))
    |}""".stripMargin)(
    "Tensor(0, 1, 3, 4) Tensor(0, 3, 3, 4)",
    "Tensor(10.0, 15.0, 20.0, 0.0)",
    "Tensor(1.0, 3.0, 6.0) Tensor(1.0, NaN, 4.5) Tensor(4.0, 6.0) Tensor(1, 0, 2) Tensor(2.0, 6.0)",
    "-6.0 + 11.0x - 6.0x^2 + 1.0x^3 | 0.0 | 11.0 - 12.0x + 3.0x^2 | -13.0 + 22.0x - 12.0x^2 + 2.0x^3 | (6.0 - 5.0x + 1.0x^2, 0.0)",
    "Vector(1, 2, 3) Vector(0.0+1.0i, 0.0-1.0i) 1.0 + 2.0x + 2.0x^2",
    "true")

  testProgram("parts that share their numbers", """import jez.math.tensor.*
    |import jez.random.Random
    |fn main(): Unit = {
    |  vl a = Tensor.from(0 until 24).reshaped(2, 3, 4)
    |  vl v = a[1, :, ::-2]
    |  print(v)
    |  print("${v == v.compact} ${Map(v -> 1).get(v.compact)} ${v.transposed.toVector} ${v.along(0).sum} ${v.along(1).maxIndex}")
    |  print("${(v + v.compact).sum} ${v[1, 0]} ${v.at(Vector(2, 1))} ${a[:, :, 1].reshaped(6)} ${a[0:0].sum} ${v.max} ${(v > 18).count} ${v.map(_ * 2).sum}")
    |  print("${v.transposed.flipped(1).expanded(0).squeezed.toVector} ${a[1, 2, :].dot(a[0, 1, :])} ${Tensor(1, 2).expanded(1).stretched(2, 3).along(1).sum}")
    |  vl m = v.toMtTensor
    |  m[:, 0] = v[:, 1]
    |  m[0, :] = m[2, :]
    |  print("${m.toTensor.toVector} ${v.toVector}")
    |  // Each number is the sum of its products with one rounding for each.
    |  vl random = Random(3)
    |  vl x = Tensor.normal(random, 70, 30)
    |  vl y = Tensor.normal(random, 25, 70)
    |  vl direct = x.transposed.matmul(y.transposed)
    |  print("${direct == x.transposed.compact.matmul(y.transposed.compact)} ${direct.isClose(y.matmul(x).transposed)}")
    |  vl exact = Tensor(1.0, 0.1).reshaped(1, 2).matmul(Tensor(-1.0, 10.0).reshaped(2, 1))
    |  print(exact[0, 0])
    |}""".stripMargin)(
    "Tensor 3 x 2", "15  13", "19  17", "23  21", "true Some(1) Vector(15, 19, 23, 13, 17, 21) Tensor(57, 51) Tensor(0, 0, 0)",
    "216 19 21 Tensor(1, 5, 9, 13, 17, 21) 0 23 3 216", "Vector(23, 19, 15, 21, 17, 13) 478 Tensor(3, 6)", "Vector(21, 21, 17, 17, 21, 21) Vector(15, 13, 19, 17, 23, 21)", "true true", "5.551115123125783E-17")

  for (name, code, message) <- List(
      ("shapes", "Tensor(1, 2) + Tensor(1, 2, 3)", "the shapes 2 and 3 don't fit together"),
      ("a missing axis", "Tensor(1, 2).along(1).sum", "there is no axis 1 in a tensor with 1 axes"),
      ("an index outside", "Tensor(1, 2)[2]", "there is no element 2 on axis 0, because its length is 2"),
      ("too few indexes", "Tensor(1, 2).reshaped(1, 2)[0]", "1 index doesn't give one number in a tensor with 2 axes. Write ':' for a whole axis, as in 't[0, :]'"),
      ("a wrong shape", "Tensor(1, 2, 3).reshaped(2, -1)", "3 numbers don't fit into the shape 2 x -1"),
      ("matrices that don't fit", "Tensor(1, 2).reshaped(1, 2).matmul(Tensor(1, 2).reshaped(1, 2))", "'matmul' needs as many columns on the left as rows on the right, but got 1 x 2 and 1 x 2"),
      ("a window that is too large", "Tensor(1, 2).along(0).movingSum(3)", "a window must have from 1 to 2 numbers, not 3"),
      ("lengths that differ for a letter", "einsum(\"i,i->\", Tensor(1, 2), Tensor(1, 2, 3))", "the axes 'i' have different lengths: 2 and 3"),
      ("points out of order", "interpolated(Tensor(1.0), Tensor(2.0, 1.0), Tensor(1.0, 1.0))", "'interpolated' needs points in order, but 2.0 is before 1.0"),
      ("no inverse", "Tensor(1.0, 2.0, 2.0, 4.0).reshaped(2, 2).inverse", "this matrix has no inverse")
    )
  do
    test(s"a program with $name stops") {
      val outcome = run(s"import jez.math.tensor.*\nfn main(): Unit = print($code)\n", jez.lower.BuildMode.Development)
      assert(outcome.errors.contains(message), outcome.errors)
    }

  for (code, message) <- List(
      "vl t = Tensor(1.0)\n  vl n = 2\n  print(t * n)" -> "Tensor[Double]",
      "mt t = Tensor(1.0).reshaped(1, 1)\n  t[0, 0] = 2.0" -> "a Tensor can't be changed. Use 'toMtTensor' for one that can, or 'updated' for a single number",
      "vl xs = List(1, 2)\n  print(xs[0, 1])" -> "only a Tensor takes several indexes",
      "print(Tensor(\"a\"))" -> "this needs a number, not String"
    )
  do
    test(s"the compiler rejects $code") {
      val errors = Compiler().check("test.jez", s"import jez.math.tensor.*\nfn main(): Unit = {\n  $code\n}\n", Packages.none, Nil)
      assert(errors.left.exists(_.contains(message)), errors)
    }
