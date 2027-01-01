package jez

import java.lang.Float.{float16ToFloat, floatToFloat16, floatToRawIntBits, intBitsToFloat}

import munit.FunSuite

/** Java has the same conversions, but only on a computer. */
class HalfSuite extends FunSuite:
  test("every half as a float") {
    for bits <- 0 to 0xffff do
      val (found, expected) = (Half.valueOf(bits.toShort), float16ToFloat(bits.toShort))
      assert(if expected.isNaN then found.isNaN else floatToRawIntBits(found) == floatToRawIntBits(expected), bits.toHexString)
  }

  test("floats as halves") {
    def check(bits: Int): Unit =
      val value = intBitsToFloat(bits)
      if !value.isNaN then assert(Half.bitsOf(value) == floatToFloat16(value), bits.toHexString)
      else assert(Half.valueOf(Half.bitsOf(value)).isNaN)
    // Each half, the middle to the next one, and the closest floats around both.
    for half <- 0 to 0xffff; middle <- List(0, 0x1000); near <- -2 to 2 do check(floatToRawIntBits(float16ToFloat(half.toShort)) + middle + near)
    for step <- 0 until 4000000 do check(step * 1073)
  }
