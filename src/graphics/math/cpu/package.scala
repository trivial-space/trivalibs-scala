package trivalibs.graphics.math.cpu

inline given Conversion[Float, Float] = identity
inline given Conversion[Double, Double] = identity
inline given Conversion[Float, Double] = identity
inline given Conversion[Double, Float]:
  inline def apply(x: Double): Float = x.toFloat

// Excluded on purpose, all still found by implicit search in the companion:
// - `lerpInstance`: exporting it would put its `lerp` extension in identifier
//   scope, where it hides the ops traits' richer `lerp` overload sets.
// - the tuple ⇄ class conversions: in identifier scope, a conversion to `Vec3`
//   offers `x`/`y`/`z` too, so `t.y` on a `Vec3Tuple` would be ambiguous with
//   the tuple's own extension. Converting where a `Vec3` (or tuple) is expected
//   needs only the companion.
export Vec2Tuple.given
export Vec2.{lerpInstance as _, vec2ToTuple as _, tupleToVec2 as _, given}

export Vec3Tuple.given
export Vec3.{lerpInstance as _, vec3ToTuple as _, tupleToVec3 as _, given}

export Vec4Tuple.given
export Vec4.{lerpInstance as _, vec4ToTuple as _, tupleToVec4 as _, given}

// Mat2Tuple collides with Vec4Tuple (both four Doubles), so it is not exported
// here.
// export Mat2Tuple.given
export Mat2.given

export Mat3Tuple.given
export Mat3.given

export Mat4Tuple.given
export Mat4.given
