package trivalibs.graphics.buffers

import scala.scalajs.js

/** How vertices, taken in their order or in that of the indices, form triangles,
  * lines or points. Part of a packed geometry, and read by whatever draws or
  * writes it.
  */
opaque type PrimitiveTopology = String
object PrimitiveTopology:
  val TriangleList: PrimitiveTopology = "triangle-list"
  val TriangleStrip: PrimitiveTopology = "triangle-strip"
  val LineList: PrimitiveTopology = "line-list"
  val LineStrip: PrimitiveTopology = "line-strip"
  val PointList: PrimitiveTopology = "point-list"
  extension (t: PrimitiveTopology)
    inline def toJs: js.Any = t.asInstanceOf[js.Any]
