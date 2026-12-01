package benchcompile

import trivalibs.prelude.core.{*, given}
import trivalibs.prelude.painter.{*, given}

// The same imports and a trivial body: the per-file overhead the other
// inputs are measured against.
def base(p: Painter): Double =
  val v = Vec3(1.0, 2.0, 3.0)
  v.x + v.y
