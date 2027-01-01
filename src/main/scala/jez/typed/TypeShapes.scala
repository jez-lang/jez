package jez.typed

import scala.collection.mutable

/** Describes a type for a running program, as the JSON of `TypeShape` in `shapes.jez`. All types here are complete, and
  * have a form in JSON.
  */
private[jez] object TypeShapes:
  import JsonCode.{elementOf, entryOf, hasOnlyNames, hasOwnText, isCollection, isJson, isOption, quoted}

  def of(tpe: Type): String = Shapes().shape(tpe, None)

  private final class Shapes:
    /** The records and enums that the shape is inside of. */
    private var around = Map.empty[Type, String]
    private val names = mutable.Map.empty[Type, String]

    def shape(tpe: Type, digits: Option[(Int, Int)]): String = tpe.known match
      case Type.String | Type.Char => one("Text")
      case Type.Bool               => one("Bool")
      case whole: Type.Whole       => one("Whole", s""""bits":${whole.bits}""", s""""isSigned":${whole.isSigned}""")
      case Type.Double             => one("Number", "\"bits\":64")
      case Type.Float              => one("Number", "\"bits\":32")
      case Type.Half               => one("Number", "\"bits\":16")
      case tpe if tpe.isExact      => one("Decimal", digits.toList.flatMap((digits, scale) => List(s""""digits":$digits""", s""""scale":$scale"""))*)
      case Type.Data(DataType.Option, List(inner)) => one("Optional", s""""of":${shape(inner, digits)}""")
      case tpe if tpe == Type.bytes                => one("Bytes")
      case data: Type.Data if isJson(data)         => one("Anything")
      case data: Type.Data if hasOwnText(data)     => one("Written", named(data.show))
      case data: Type.Data if data.definition.isTuple => one("Tuple", s""""parts":${data.args.map(shape(_, digits)).mkString("[", ",", "]")}""")
      case data: Type.Data if isCollection(data) =>
        entryOf(data) match
          case Some((key, value)) => one("Map", s""""key":${shape(key, None)}""", s""""value":${shape(value, digits)}""")
          case None               => one("List", s""""of":${shape(elementOf(data), digits)}""")
      case data: Type.Data =>
        around.get(data) match
          case Some(name) => one("Within", named(name))
          case None =>
            val before = around
            val name = names.getOrElseUpdate(data, (data.show +: LazyList.from(2).map(i => s"${data.show}$i")).find(name => !names.values.exists(_ == name)).get)
            around += data -> name
            val definition = data.definition
            val result =
              if definition.isRecord then one("Record", named(name), fields(definition.cases.head, data))
              else
                val cases = definition.cases.map(one => s"{${named(one.naming.name)},${fields(one, data)}${aliases(one.naming)}}").mkString(""""cases":[""", ",", "]")
                if hasOnlyNames(definition) then one("Names", named(name), cases)
                else one("Choice", named(name), s""""tag":${quoted(definition.tag)}""", cases)
            around = before
            result
      case Type.Unknown => one("Anything") // An error is known already.
      case other        => throw IllegalArgumentException(s"$other has no form in JSON")

    private def one(kind: String, fields: String*): String = (s""""type":"$kind"""" +: fields).mkString("{", ",", "}")

    private def named(name: String): String = s""""name":${quoted(name)}"""

    private def aliases(naming: Naming): String = if naming.aliases.isEmpty then "" else naming.aliases.map(quoted).mkString(""","aliases":[""", ",", "]")

    private def fields(dataCase: DataCase, data: Type.Data): String =
      (for (field, tpe) <- dataCase.parameters.zip(dataCase.fieldTypes(data.args)) if !field.naming.isSkipped yield
        s"""{${named(field.naming.name)},"shape":${shape(FieldInFile.typeOf(field.naming, tpe), field.naming.digits)},"isRequired":${!field.hasDefault && !isOption(tpe)}${aliases(field.naming)}}""")
        .mkString(""""fields":[""", ",", "]")
