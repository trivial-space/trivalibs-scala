package trivalibs.utils

import scala.NamedTuple.AnyNamedTuple
import scala.NamedTuple.NamedTuple
import scala.quoted.*
import scala.scalajs.js

/** The fields of a plain class `T`, known while compiling only. Code that is
  * generic in a named tuple can work with classes through it:
  * {{{
  * class WallVertex(val position: Vec3, val uv: Vec2)
  * // ClassFields[WallVertex] { type AsTuple = (position: Vec3, uv: Vec2) }
  * }}}
  * Every class has one whose constructor takes one list of public fields (`val`
  * or `var`); nothing is declared. Tuples, traits and JS classes have none.
  *
  * Ask for it with `summonFrom` in `inline` code, then read fields with
  * [[ClassFields.read]] and build new values with [[ClassFields.combine]]. Both
  * expand to plain field access and a constructor call.
  */
sealed trait ClassFields[T]:
  /** The named tuple with the same fields, in the order of the constructor. */
  type AsTuple <: AnyNamedTuple

object ClassFields:

  transparent inline given derived: [T] => ClassFields[T] = ${ derivedImpl[T] }

  /** Field `i` of `t`, whose type is `H`. `i` has to be a constant. */
  inline def read[T, H](t: T, inline i: Int): H = ${ readImpl[T, H]('t, 'i) }

  /** A new `T`, field by field from those of `a` and `b`: `f` gets the index of
    * the field and both values, and returns a value of the same type.
    */
  inline def combine[T](a: T, b: T, inline f: (Int, Any, Any) => Any): T =
    ${ combineImpl[T]('a, 'b, 'f) }

  /** The compile error `T <problem>: <reason>. <advice>`. An empty `reason` is
    * replaced by the one why `T` has no [[ClassFields]].
    */
  inline def refuse[T](
      inline problem: String,
      inline reason: String,
      inline advice: String,
  ): Nothing =
    ${ refuseImpl[T]('problem, 'reason, 'advice) }

  /** The fields with their types, or the reason why `T` has none. */
  private def fieldsOf(using
      Quotes,
  )(
      tpe: quotes.reflect.TypeRepr,
  ): Either[String, List[(quotes.reflect.Symbol, quotes.reflect.TypeRepr)]] =
    import quotes.reflect.*
    val cls = tpe.typeSymbol
    if !cls.isClassDef then Left("its type is not known here")
    else if cls.flags.is(Flags.Trait) || cls.flags.is(Flags.Abstract)
      || cls.flags.is(Flags.Module) || cls == defn.StringClass
      || tpe <:< TypeRepr.of[Tuple] || tpe <:< TypeRepr.of[AnyVal]
      || tpe <:< TypeRepr.of[js.Any]
    then Left("it is not a plain class with fields")
    else
      val ctor = cls.primaryConstructor
      val lists = ctor.paramSymss.filterNot(_.exists(_.isTypeParam))
      if ctor.flags.is(Flags.Private) || ctor.flags.is(Flags.Protected) then
        Left("its constructor is not public")
      else if lists.length != 1 || lists.head.isEmpty then
        Left("its constructor needs one list of fields")
      else
        val fields = lists.head.map(p => cls.fieldMember(p.name))
        val hidden = lists.head
          .zip(fields)
          .find: (_, f) =>
            f == Symbol.noSymbol || !f.flags.is(Flags.ParamAccessor)
              || f.flags.is(Flags.Private) || f.flags.is(Flags.Protected)
              || f.privateWithin.isDefined
        hidden match
          case Some((p, _)) =>
            Left(s"\"${p.name}\" has to be a public field, `val ${p.name}`")
          case None => Right(fields.map(f => (f, tpe.memberType(f).widen)))

  private def derivedImpl[T: Type](using Quotes): Expr[ClassFields[T]] =
    import quotes.reflect.*
    val tpe = TypeRepr.of[T].dealias
    fieldsOf(tpe) match
      case Left(reason) =>
        report.errorAndAbort(s"${tpe.show} has no ClassFields: $reason")
      case Right(fields) =>
        def tuple(types: List[TypeRepr]): TypeRepr =
          types.foldRight(TypeRepr.of[EmptyTuple]): (head, tail) =>
            TypeRepr.of[*:].appliedTo(List(head, tail))
        val names = fields.map((f, _) => ConstantType(StringConstant(f.name)))
        val named = TypeRepr
          .of[NamedTuple]
          .appliedTo(List(tuple(names), tuple(fields.map(_._2))))
        named.asType match
          case '[type r <: AnyNamedTuple; r] =>
            '{ null.asInstanceOf[ClassFields[T] { type AsTuple = r }] }

  private def readImpl[T: Type, H: Type](t: Expr[T], i: Expr[Int])(using
      Quotes,
  ): Expr[H] =
    import quotes.reflect.*
    fieldsOf(TypeRepr.of[T].dealias) match
      case Left(reason)  => report.errorAndAbort(reason)
      case Right(fields) =>
        Select(t.asTerm, fields(i.valueOrAbort)._1).asExprOf[H]

  private def combineImpl[T: Type](
      a: Expr[T],
      b: Expr[T],
      f: Expr[(Int, Any, Any) => Any],
  )(using Quotes): Expr[T] =
    import quotes.reflect.*
    val tpe = TypeRepr.of[T].dealias
    fieldsOf(tpe) match
      case Left(reason)  => report.errorAndAbort(reason)
      case Right(fields) =>
        def build(x: Expr[T], y: Expr[T]): Expr[T] =
          val args = fields.zipWithIndex.map: (field, i) =>
            val (symbol, fieldType) = field
            val left = Select(x.asTerm, symbol).asExpr
            val right = Select(y.asTerm, symbol).asExpr
            val value = Expr.betaReduce('{ $f(${ Expr(i) }, $left, $right) })
            fieldType.asType match
              case '[h] => '{ $value.asInstanceOf[h] }.asTerm
          val create =
            Select(New(Inferred(tpe)), tpe.typeSymbol.primaryConstructor)
          val typed =
            if tpe.typeArgs.isEmpty then create
            else TypeApply(create, tpe.typeArgs.map(t => Inferred(t)))
          Apply(typed, args).asExprOf[T]
        '{
          val x = $a
          val y = $b
          ${ build('x, 'y) }
        }

  private def refuseImpl[T: Type](
      problem: Expr[String],
      reason: Expr[String],
      advice: Expr[String],
  )(using Quotes): Expr[Nothing] =
    import quotes.reflect.*
    val tpe = TypeRepr.of[T].dealias
    val why =
      if reason.valueOrAbort != "" then reason.valueOrAbort
      else fieldsOf(tpe).left.getOrElse("one of its fields does not fit")
    report.errorAndAbort(
      s"${tpe.show(using Printer.TypeReprShortCode)} ${problem.valueOrAbort}: $why. ${advice.valueOrAbort}",
    )
