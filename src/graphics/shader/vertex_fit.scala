package trivalibs.graphics.shader

import scala.NamedTuple.AnyNamedTuple
import scala.compiletime.*
import scala.compiletime.ops.string.+

/** Compile-time check that a form's vertices have every attribute a shade
  * needs. Runs at each `painter.shape(form, shade)` call and leaves nothing in
  * the linked code.
  */
object VertexFit:

  /** Compiles only if vertices of schema `A` can be drawn by a shade with the
    * attributes `S`:
    *
    *   - `A` is a named tuple: every attribute of `S` is a field of `A` with
    *     the same name and format. The order and further fields of `A` do not
    *     matter.
    *   - `A` is a plain tuple or a single type: its fields are the attributes
    *     of `S`, in order and complete. Without names, two attributes of the
    *     same type in the wrong order are not detected.
    *
    * `Float` and `Double` are the same format. Both schemas must be known at
    * the call: code generic in one of them has to be `inline`.
    */
  inline def check[A, S]: Unit =
    summonFrom:
      case _: (A =:= S) => ()
      case _            =>
        inline erasedValue[S] match
          case _: EmptyTuple    => ()
          case _: AnyNamedTuple =>
            checkForm[
              A,
              NamedTuple.Names[S & AnyNamedTuple],
              NamedTuple.DropNames[S & AnyNamedTuple],
            ]
          case _ =>
            error(
              "The attributes of the shade are not known here: name its type, or make the enclosing method inline",
            )

  private inline def checkForm[A, SN <: Tuple, ST <: Tuple]: Unit =
    inline erasedValue[A] match
      case _: Tuple         => checkInOrder[A & Tuple, SN, ST]
      case _: AnyNamedTuple =>
        checkByName[
          NamedTuple.Names[A & AnyNamedTuple],
          NamedTuple.DropNames[A & AnyNamedTuple],
          SN,
          ST,
        ]
      case _ =>
        summonFrom:
          case _: F32Type[A] => checkInOrder[A *: EmptyTuple, SN, ST]
          case _             =>
            error(
              "The vertex type of the form is not known here: name it, as in Form[(position: Vec3, uv: Vec2)], or make the enclosing method inline",
            )

  // ---- by name ----

  private inline def checkByName[
      AN <: Tuple,
      AT <: Tuple,
      SN <: Tuple,
      ST <: Tuple,
  ]: Unit =
    inline (erasedValue[SN], erasedValue[ST]) match
      case (_: EmptyTuple, _)           => ()
      case (_: (n *: nr), _: (t *: tr)) =>
        checkField[AN, AT, n, t]
        checkByName[AN, AT, nr, tr]

  private inline def checkField[AN <: Tuple, AT <: Tuple, N, T]: Unit =
    inline (erasedValue[AN], erasedValue[AT]) match
      case (_: EmptyTuple, _) =>
        error(
          constValue[
            "The shade needs the attribute \"" + (N & String) +
              "\", the form does not have it",
          ],
        )
      case (_: (n *: nr), _: (t *: tr)) =>
        inline erasedValue[n] match
          case _: N => checkFormat[t, T, N]
          case _    => checkField[nr, tr, N, T]

  // ---- by order ----

  private inline def checkInOrder[
      AT <: Tuple,
      SN <: Tuple,
      ST <: Tuple,
  ]: Unit =
    inline (erasedValue[SN], erasedValue[ST]) match
      case (_: EmptyTuple, _) =>
        inline erasedValue[AT] match
          case _: EmptyTuple => ()
          case _             =>
            error(
              "The vertices of the form have no names and more fields than the shade has attributes. Without names both must match exactly",
            )
      case (_: (n *: nr), _: (t *: tr)) =>
        inline erasedValue[AT] match
          case _: (h *: hr) =>
            checkFormat[h, t, n]
            checkInOrder[hr, nr, tr]
          case _: EmptyTuple =>
            error(
              constValue[
                "The shade needs the attribute \"" + (n & String) +
                  "\", the form does not have it",
              ],
            )

  // ---- one attribute ----

  private inline def checkFormat[A, S, N]: Unit =
    summonFrom:
      case _: (A =:= S) => ()
      case _            =>
        inline (erasedValue[A], erasedValue[S]) match
          case (_: Float, _: Double) => ()
          case (_: Double, _: Float) => ()
          case _                     =>
            error(
              constValue[
                "The attribute \"" + (N & String) +
                  "\" has another type in the form than in the shade",
              ],
            )
