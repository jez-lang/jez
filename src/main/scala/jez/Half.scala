package jez

import java.lang.Float.{floatToRawIntBits, intBitsToFloat}

/** Numbers with 16 bits, as `runtime.c` converts them. Java has this too, but not in a browser. */
object Half:
  /** The closest one, and the even one of two that are equally close. */
  def bitsOf(value: Float): Short =
    val bits = floatToRawIntBits(value)
    val size = bits & 0x7fffffff
    val result =
      if size > 0x7f800000 then 0x7e00
      else if size >= 0x47800000 then 0x7c00
      else if size < 0x38800000 then floatToRawIntBits(intBitsToFloat(size) + 0.5f) - 0x3f000000
      else
        val normal = size - (112 << 23)
        (normal + 0xfff + (normal >> 13 & 1)) >> 13
    (result | (bits >>> 16 & 0x8000)).toShort

  def valueOf(half: Short): Float =
    // The factor corrects the exponent, also for numbers that have none of their own.
    val bits = floatToRawIntBits(intBitsToFloat((half & 0x7fff) << 13) * intBitsToFloat((127 + 112) << 23))
    val special = if (half & 0x7c00) == 0x7c00 then 0x7f800000 else 0
    intBitsToFloat(bits | special | (half & 0x8000) << 16)
