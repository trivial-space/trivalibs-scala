package trivalibs.graphics.geometry

import scala.scalajs.js

/** How vertices, taken in their order or in that of the indices, form triangles,
  * lines or points. The values are the names WebGPU uses. Part of a
  * [[BufferedGeometry]]; a form of the painter takes it from there or has its
  * own.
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
