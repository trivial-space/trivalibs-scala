package trivalibs.graphics.painter

import munit.FunSuite
import trivalibs.graphics.buffers.*
import trivalibs.graphics.math.cpu.{*, given}
import trivalibs.graphics.math.gpu.Expr.Sampler
import trivalibs.graphics.shader.*
import trivalibs.graphics.shader.given
import trivalibs.utils.js.*

import scala.compiletime.testing.typeChecks

/** `bind` checks names and value types against the shade's schemas at compile
  * time, like the shader DSL does. Each negative case asserts the intended
  * message (munit's `compileErrors`), so a test cannot pass on an unrelated
  * error; the positive controls keep the negatives from passing vacuously.
  */
class BindChecksTest extends FunSuite:

  type U = (
      mvp: VertexUniform[Mat4],
      tint: FragmentUniform[Vec4],
      time: Double,
      smp: FragmentUniform[Sampler],
      stops: FragmentUniform[UniformArray[Vec4, 4]],
  )
  type P = (src: FragmentPanel)

  test("well-typed binds compile, on shapes and layers"):
    assert(typeChecks("""(??? : Shape[U, P]).bind("mvp" := Mat4.identity)"""))
    assert(
      typeChecks(
        """(??? : Shape[U, P]).bind("tint" := Vec4(1, 0, 0, 1), "time" := 0.5)""",
      ),
    )
    assert(typeChecks("""(??? : Shape[U, P]).bind("time" := 0.5f)"""))
    assert(
      typeChecks(
        """(??? : Shape[U, P]).bind("tint" := (??? : BufferBinding[Vec4]))""",
      ),
    )
    assert(
      typeChecks("""(??? : Shape[U, P]).bind("smp" := (??? : GPUSampler))"""),
    )
    assert(typeChecks("""(??? : Shape[U, P]).bind("src" := (??? : Panel))"""))
    assert(
      typeChecks("""(??? : Shape[U, P]).bind("src" := (??? : PanelBinding))"""),
    )
    assert(typeChecks("""(??? : Shape[U, P]).bind("stops" := Arr(Vec4(1)))"""))
    assert(typeChecks("""(??? : Layer[U, P]).bind("time" := 1.0)"""))

  test("an unknown name does not compile"):
    val errs = compileErrors("""(??? : Shape[U, P]).bind("nope" := 1.0)""")
    assert(errs.contains("Name not found in Uniforms or Panel bindings"), errs)

  test("a value of the wrong type does not compile"):
    val errs = compileErrors("""(??? : Shape[U, P]).bind("mvp" := Vec4(1))""")
    assert(errs.contains("Binding type mismatch"), errs)

  test("a binding of the wrong type does not compile"):
    val errs = compileErrors(
      """(??? : Shape[U, P]).bind("tint" := (??? : BufferBinding[Vec3]))""",
    )
    assert(errs.contains("Binding type mismatch"), errs)

  test("a sampler on a non-sampler field does not compile"):
    val errs = compileErrors(
      """(??? : Shape[U, P]).bind("time" := (??? : GPUSampler))""",
    )
    assert(errs.contains("is not a Sampler"), errs)

  test("a uniform value on a panel field does not compile"):
    val errs = compileErrors("""(??? : Shape[U, P]).bind("src" := 1.0)""")
    assert(errs.contains("must be a Panel or PanelBinding"), errs)

  test("a panel on a uniform field does not compile"):
    val errs =
      compileErrors("""(??? : Shape[U, P]).bind("time" := (??? : Panel))""")
    assert(errs.contains("Binding type mismatch"), errs)

  test("an Arr of the wrong element type on an array field does not compile"):
    val errs = compileErrors("""(??? : Shape[U, P]).bind("stops" := Arr(1.0))""")
    assert(errs.contains("UniformArray field takes"), errs)

  test("one wrong pair in a multi-pair bind does not compile"):
    val errs = compileErrors(
      """(??? : Shape[U, P]).bind("tint" := Vec4(1), "time" := Vec2(1, 2))""",
    )
    assert(errs.contains("Binding type mismatch"), errs)
