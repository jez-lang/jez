---
title: Tensors
description: Numbers with several axes, matrices and linear algebra, similar to NumPy, in the package jez.math.tensor.
---

A `Tensor` has numbers of one type along any count of axes. A vector has one axis, a matrix two, and a stack of pictures three or more:

```jez
import jez.math.tensor.*

fn main(): Unit = {
  vl prices = Tensor.rows(Vector(Vector(2.5, 3.0, 4.0), Vector(1.0, 2.0, 6.0)))
  print(prices)
  print(prices * 1.5)
  print(prices.along(0).mean)
}
```

```text title="Output"
Tensor 2 x 3
2.5  3.0  4.0
1.0  2.0  6.0
Tensor 2 x 3
3.75   4.5   6.0
 1.5   3.0   9.0
Tensor(1.75, 2.5, 5.0)
```

The numbers are `Double`, `Float`, `Int`, `Long` or `ULong`. A `Tensor` can't be changed: each step gives a new one. An [`MtTensor`](#changing-in-place) can.

## Making one

| Call | Result |
| --- | --- |
| `Tensor(1.0, 2.0)`, `Tensor.from(collection)` | A vector |
| `Tensor.rows(rows)` | A matrix from a `Vector` of rows |
| `Tensor.from(0 until 6).reshaped(2, 3)` | Any shape. One length can be `-1`, which stands for what is left. |
| `Tensor.zeros[Double](2, 3)`, `ones`, `filled(number, 2, 3)` | The same number everywhere |
| `Tensor.identity[Double](3)` | 1 on the diagonal, and 0 elsewhere |
| `Tensor.spaced(0, 1, 11)` | Numbers with the same distance between them |
| `Tensor.normal(random, 2, 3)`, `uniform` | Numbers from a [`Random`](/docs/library/random/) |
| `Tensor.joined(tensors, axis = 0)`, `stacked` | Several along an axis that they have, or along a new one |

## Numbers and parts

An index for each axis gives a number. With a [slice](/docs/library/collection-methods/#indexes-and-slices) in at least one place, it is a part. Axes with an index are gone in it, and `:` stands for a whole axis:

```jez
import jez.math.tensor.*

fn main(): Unit = {
  vl table = Tensor.from(0 until 12).reshaped(3, 4)
  print(table[1, 2])
  print(table[1, :])
  print(table[:, -1])
  print(table[:2, ::2])
}
```

```text title="Output"
6
Tensor(4, 5, 6, 7)
Tensor(3, 7, 11)
Tensor 2 x 2
0  2
4  6
```

`take(axis, indexes)` picks several places in any order. `transposed`, `ordered(2, 0, 1)`, `expanded(axis)`, `squeezed`, `flipped(axis)` and `rolled(axis, by)` change the shape or the order.

## Changing in place

An `MtTensor` is filled and changed like an `Array`. Every index and slice works on the left side too, and takes a number or a tensor:

```jez
import jez.math.tensor.*

fn main(): Unit = {
  vl board = MtTensor.zeros[Int](3, 4)
  board[0, 1] = 5
  board[1, :] = 7
  board[:, -1] += Tensor(1, 2, 3)
  print(board)
  print(board.toTensor.sum)
}
```

```text title="Output"
MtTensor 3 x 4
0  5  0  1
7  7  7  9
0  0  0  3
39
```

`MtTensor.filled(number, 3, 4)` and `t.toMtTensor` make one, and `toTensor` gives a copy that stays the same. `change(f)` replaces each number, and `fill(number)` all of them.

## Different shapes

Operators work on the numbers at the same places. If one tensor has the length 1 on an axis or lacks an axis in front, it is repeated there. So a number, a row or a column fits a matrix:

```jez
import jez.math.tensor.*

fn main(): Unit = {
  vl points = Tensor(1.0, 10.0, 3.0, 30.0).reshaped(2, 2)
  print(points - points.along(0).mean)
  print(points / points.along(1).sum.expanded(1))
}
```

```text title="Output"
Tensor 2 x 2
 -1.0  -10.0
  1.0   10.0
Tensor 2 x 2
0.09090909090909091   0.9090909090909091
0.09090909090909091   0.9090909090909091
```

Shapes that don't fit stop the program. Both sides need the same type of numbers, and `t.map(_.toDouble)` converts.

## Calculating

| Method | Result |
| --- | --- |
| `sum`, `product`, `min`, `max`, `mean`, `median`, `quantile(0.9)`, `variance()`, `deviation()` | One number for all. `variance(sample = true)` divides by one less. |
| `along(axis).sum` and all others of these | One for each line along the axis. `-1` is the last axis. |
| `along(axis).runningSum`, `differences`, `sorted`, `maxIndex`, `minIndex` | Calculations that only work along an axis |
| `map(f)`, `zip(other, f)` | The results of a function |
| `sqrt`, `exp`, `log`, `sin`, `cos`, `tanh`, `pow(x)`, `abs`, `clamped(low, high)` | Functions for each number |
| `larger(other)`, `smaller(other)` | The larger or smaller one at each place |

## Comparing

`<`, `<=`, `>`, `>=` and `equals` compare each place and give a `Mask`. `==` says whether two tensors are the same.

```jez
import jez.math.tensor.*

fn main(): Unit = {
  vl values = Tensor(3, -1, 4, -5)
  vl isNegative = values < 0
  print(isNegative.count)
  print(values.filter(isNegative))
  print(isNegative.choose(Tensor.zeros(4), values))
  print(isNegative.both(values > -3).indexes)
}
```

```text title="Output"
2
Tensor(-1, -5)
Tensor(3, 0, 4, 0)
Vector(Vector(1))
```

A mask also has `any`, `all`, `either`, `inverted` and `toNumbers`. Results of calculations are rarely exactly the same, so compare them with `isClose`.

## Moving windows and convolution

| Method | Result |
| --- | --- |
| `along(axis).movingSum(3)`, `movingMean`, `movingMin`, `movingMax` | One result for each 3 numbers next to each other. A larger window takes no longer. |
| `along(axis).windows(3, step = 1)` | The windows themselves, on a new last axis |
| `a.convolved(b)` | The sums of the products while `b` moves over `a`. `Edges.Same` keeps the length, and `Edges.Inside` leaves out results at the edges. |

```jez
import jez.math.tensor.*

fn main(): Unit = {
  vl visitors = Tensor(3, 1, 4, 1, 5, 9)
  print(visitors.along(0).movingMean(2))
  print(visitors.along(0).movingMax(3))
  print(visitors.convolved(Tensor(1, 2, 1), Edges.Inside))
}
```

```text title="Output"
Tensor(2.0, 2.5, 2.5, 3.0, 7.0)
Tensor(4, 4, 5, 9)
Tensor(9, 10, 11, 20)
```

## Missing numbers

`NaN` stands for a missing number. `t.along(0).withoutNaN` leaves it out of `sum`, `mean`, `min`, `max`, `median`, `quantile`, `variance`, `deviation` and `count`, and `t.withoutNaN` gives a vector with all others.

## Places and lines

`sorted.placesFor(numbers)` says where numbers belong in a vector that is in order. `interpolated(at, xs, ys)` gives the heights of a line through points. For curves, see [Polynomials](/docs/library/math/#polynomials).

```jez
import jez.math.tensor.*

fn main(): Unit = {
  print(Tensor(10, 20, 30).placesFor(Tensor(5, 20, 99)))
  print(interpolated(Tensor(1.5, 3.0), Tensor(1.0, 2.0, 4.0), Tensor(10.0, 20.0, 0.0)))
}
```

```text title="Output"
Tensor(0, 1, 3)
Tensor(15.0, 10.0)
```

## Matrices

`*` multiplies the numbers at the same places. `matmul` is the product of matrices, or of a matrix and a vector, and `dot` that of two vectors. Large products run on all processor cores. They add each product with a single rounding (FMA), and the result is the same on every computer.

```jez
import jez.math.tensor.*

fn main(): Unit = {
  vl a = Tensor(2.0, 0.0, 0.0, 4.0).reshaped(2, 2)
  print(a.matmul(Tensor(1.0, 1.0)))
  print(a.solve(Tensor(6.0, 8.0)))
  print(a.determinant)
}
```

```text title="Output"
Tensor(2.0, 4.0)
Tensor(3.0, 2.0)
8.0
```

| Method | Result |
| --- | --- |
| `solve(right)` | The `x` with `a.matmul(x) == right`. It is faster and more precise than `inverse`. |
| `leastSquares(right)` | The closest `x`, for more equations than unknowns, such as a line through points |
| `inverse`, `determinant`, `trace`, `diagonal`, `rank`, `norm` | |
| `cholesky` | A lower triangle, or `None` if there is none |
| `qr` | `q` and `r` |
| `eigenSymmetric` | `values` from the smallest one, and `vectors` as columns. It only reads the lower half. |
| `eigen` | The same for any square matrix. `values` and `vectors` are [complex](#waves). |
| `singular` | `u`, `values` from the largest one, and `v` |

These need `Double` or `Float`. A matrix without an inverse stops `solve` and `inverse`.

`einsum` multiplies and adds by a rule with a letter for each axis. Letters that aren't in the result are summed up:

```jez
import jez.math.tensor.*

fn main(): Unit = {
  vl a = Tensor(1, 2, 3, 4).reshaped(2, 2)
  print(einsum("ij,jk->ik", a, a) == a.matmul(a))
  print(einsum("ij,ij->i", a, a))
  print(einsum("ii->i", a))
}
```

```text title="Output"
true
Tensor(5, 25)
Tensor(1, 4)
```

## Mostly zeros

A `SparseMatrix` stores only the numbers that aren't zero, so one with a million rows and columns fits into memory. Make it from rows, columns and numbers in any order. Numbers for the same place are added up:

```jez
import jez.math.tensor.*

fn main(): Unit = {
  vl a = SparseMatrix.from(3, 3, List((0, 0, 2.0), (0, 2, 1.0), (1, 1, 4.0), (2, 2, 5.0)))
  print("${a.count} ${a.at(0, 2)} ${a.at(2, 0)} ${a.row(0)}")
  print(a.matmul(Tensor(1.0, 2.0, 3.0)))
  print(a.matmulSparse(a.transposed))
}
```

```text title="Output"
4 1.0 0.0 Vector((0, 2.0), (2, 1.0))
Tensor(5.0, 8.0, 15.0)
SparseMatrix 3 x 3((0, 0) -> 5.0, (0, 2) -> 5.0, (1, 1) -> 16.0, (2, 0) -> 5.0, (2, 2) -> 25.0)
```

`+`, `-` and `*` work number by number, `matmul` takes a `Tensor`, and `matmulSparse` another `SparseMatrix`. There are also `scaled`, `map` and `filter` for the numbers that aren't zero, `rowSums`, `columnSums`, `diagonal`, `entries`, `SparseMatrix.fromTensor` and `toTensor`. `solvePositive(right)` finds the `x` for which `a.matmul(x)` is `right`, step by step, if the matrix is symmetric and positive definite, and gives `None` if it doesn't get there.

## Waves

`fft(axis = -1)` splits the numbers along an axis into waves, and `inverseFft` puts them together again. The result is a `ComplexTensor` with the tensors `real` and `imaginary`, and with `abs`, `phase`, `conjugate`, `scaled(factors)`, `+`, `-`, `*` and `matmul`. `t.fft(0).fft(1)` is the transform of a picture. For real numbers, `realFft` leaves out the second half, which mirrors the first one.

```jez
import jez.math.tensor.*

fn main(): Unit = {
  vl signal = Tensor(1.0, 2.0, 3.0, 2.0)
  vl waves = signal.realFft()
  print(waves.abs)
  print(waves.inverseRealFft(4))
}
```

```text title="Output"
Tensor(8.0, 2.0, 0.0)
Tensor(1.0, 2.0, 3.0, 2.0)
```

[Complex numbers](/docs/library/math/#complex-numbers-and-waves) has the same for collections.

## Files of NumPy

`t.toNpy` gives the bytes of a `.npy` file, and `Tensor.fromNpy[Double](bytes)` reads them. Write and read them with [files](/docs/library/files/). Whole numbers, decimal numbers and booleans of every size work, and a number that doesn't fit into the type is an error. So is a header with a mistake or an unknown version.

```jez
import jez.math.tensor.*

fn main(): Unit = {
  vl bytes = Tensor(1, 2, 3).toNpy
  print(Tensor.fromNpy[Double](bytes))
  print(Tensor.fromNpy[Int]("no tensor".toBytes))
}
```

```text title="Output"
Ok(Tensor(1.0, 2.0, 3.0))
Err(BinaryError(this isn't a file of NumPy, which would start with 'NUMPY', 0))
```

## Coming from NumPy

| NumPy | jez |
| --- | --- |
| `np.arange(6).reshape(2, 3)` | `Tensor.from(0 until 6).reshaped(2, 3)` |
| `a[0]` of a matrix | `a[0, :]` |
| `a[:, None]` | `a.expanded(1)` |
| `a.sum(axis=0)`, with `keepdims=True` | `a.along(0).sum`, and then `.expanded(0)` |
| `a @ b`, `a.T` | `a.matmul(b)`, `a.transposed` |
| `np.where(m, a, b)`, `a[m]` | `m.choose(a, b)`, `a.filter(m)` |
| `np.argmax(a, axis=1)`, `np.cumsum(a, axis=1)` | `a.along(1).maxIndex`, `a.along(1).runningSum` |
| `np.concatenate`, `np.stack` | `Tensor.joined`, `Tensor.stacked` |
| `np.linalg.lstsq`, `svd`, `eigh` | `leastSquares`, `singular`, `eigenSymmetric` |
| `np.linalg.eig`, `np.einsum`, `np.fft.rfft` | `eigen`, `einsum`, `realFft` |
| `np.convolve(a, b, "valid")`, `sliding_window_view` | `a.convolved(b, Edges.Inside)`, `a.along(0).windows(3)` |
| `np.searchsorted`, `np.interp`, `np.nanmean(a, axis=0)` | `placesFor`, `interpolated`, `a.along(0).withoutNaN.mean` |
| `np.save`, `np.load` | `toNpy`, `Tensor.fromNpy` |
| `a[0, 1] = 5` | `m[0, 1] = 5` for an `MtTensor`, or `a.updated(Vector(0, 1), 5)` for a changed copy |

As in NumPy, a part such as `a[:, 0]` shares the numbers of the whole tensor, and so do `transposed`, `expanded` and `flipped`. So they take no time, but even a small part keeps all numbers in memory. `part.compact` copies them. That also helps if you calculate many times with the same column or transposed matrix. Since a `Tensor` never changes, sharing makes no other difference. A part of an `MtTensor` is a copy.
