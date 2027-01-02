package trivalibs.graphics.math.cpu

import trivalibs.graphics.interpolation.NoLerp
import trivalibs.graphics.math.*

// === implementations for common matrix types ===
type Mat2Tuple = (Double, Double, Double, Double)

// format: off
object Mat2Tuple extends Mat2ImmutableOps[Mat2Tuple]:
  inline def create(m00: Double, m01: Double, m10: Double, m11: Double) = (m00, m01, m10, m11)
  inline given Mat2ImmutableOps[Mat2Tuple] = Mat2Tuple
// format: on

  given Mat2Base[Mat2Tuple]:
    extension (m: Mat2Tuple)
      inline def m00 = m._1
      inline def m01 = m._2
      inline def m10 = m._3
      inline def m11 = m._4


// format: off
/** Mutable 2×2 matrix — 2D rotation/scale. `*` (matrix or vector),
  * `.determinant`, `.inverse`, `.transpose`. Column-major; siblings
  * `Mat2Tuple`. */
final class Mat2(
    var m00: Double = 1.0, var m01: Double = 0.0,
    var m10: Double = 0.0, var m11: Double = 1.0
)
// format: on

// format: off
object Mat2 extends Mat2ImmutableOps[Mat2]:
  inline def create(m00: Double, m01: Double, m10: Double, m11: Double) = Mat2(m00, m01, m10, m11)
  inline given Mat2ImmutableOps[Mat2] = Mat2
  given NoLerp[Mat2]()
// format: on

  given Mat2Mutable[Mat2]:
    extension (m: Mat2)
      inline def m00: Double = m.m00
      inline def m01: Double = m.m01
      inline def m10: Double = m.m10
      inline def m11: Double = m.m11
      inline def m00_=(v: Double) = m.m00 = v
      inline def m01_=(v: Double) = m.m01 = v
      inline def m10_=(v: Double) = m.m10 = v
      inline def m11_=(v: Double) = m.m11 = v

  given Mat2MutableOps[Mat2]()
