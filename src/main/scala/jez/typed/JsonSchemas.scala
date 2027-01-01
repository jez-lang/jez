package jez.typed

import scala.collection.mutable

/** Makes the JSON Schema of a type, for draft 2020-12. It describes what `Json.read` accepts and `toJson` writes. All
  * types here are complete, and have a form in JSON.
  */
private[jez] object JsonSchemas:
  import JsonCode.{elementOf, entryOf, hasOnlyNames, hasOwnText, isCollection, isJson, quoted}

  def of(tpe: Type): String =
    val definitions = Definitions(Some(tpe.known), "#/$defs/")
    val root = definitions.schema(tpe, isRoot = true)
    val others = definitions.all
    val fields = List(""""$schema":"https://json-schema.org/draft/2020-12/schema"""") ++ Option.when(root != "{}")(root.drop(1).dropRight(1))
      ++ Option.when(others.nonEmpty)(others.map((name, schema) => s"${quoted(name)}:$schema").mkString(""""$defs":{""", ",", "}"))
    fields.mkString("{", ",", "}")

  /** Types that several descriptions in one document refer to. */
  private[jez] final class Components:
    private val prefix = "#/components/schemas/"
    private val definitions = Definitions(None, prefix)
    private val reference = s""""\\Q$prefix\\E(\\w+)"""".r

    /** The schema, and on a line for each type behind it, its name, a space and its schema. */
    def part(tpe: Type): String =
      val schema = definitions.schema(tpe)
      val all = definitions.all.toMap
      def within(text: String, found: List[String]): List[String] =
        reference.findAllMatchIn(text).map(_.group(1)).foldLeft(found)((found, name) => if found.contains(name) then found else within(all(name), name :: found))
      (schema :: within(schema, Nil).reverse.map(name => s"$name ${all(name)}")).mkString("\n")

  /** Records and enums inside the type get a name behind `prefix`, so that they can refer to each other. */
  private final class Definitions(root: Option[Type], prefix: String):
    private val names = mutable.LinkedHashMap.empty[Type, String]
    private val schemas = mutable.Map.empty[String, String]

    /** `api.jez` has a schema with this name. */
    private def reserved(name: String): Boolean = root.isEmpty && name == "HttpError"

    def all: List[(String, String)] = names.values.toList.map(name => name -> schemas(name))

    def schema(tpe: Type, isRoot: Boolean = false): String = tpe.known match
      case Type.String  => """{"type":"string"}"""
      case Type.Char    => """{"type":"string","minLength":1,"maxLength":1}"""
      case Type.Bool => """{"type":"boolean"}"""
      case Type.Long                               => """{"type":"integer"}"""
      case whole: Type.Whole                       => s"""{"type":"integer","minimum":${whole.lowest},"maximum":${whole.highest}}"""
      case Type.Double | Type.Float | Type.Half | Type.exact => """{"type":"number"}"""
      case Type.Data(DataType.Option, List(inner)) => orNull(schema(inner))
      case tpe if tpe == Type.bytes                => """{"type":"string","contentEncoding":"base64"}"""
      case data: Type.Data if isJson(data)         => "{}"
      case data: Type.Data if hasOwnText(data) =>
        // Only these two are always written in the form that the format has.
        val format = Map("Date" -> "date", "Instant" -> "date-time").get(data.definition.name)
        s"""{"type":"string"${format.fold("")(name => s""","format":"$name"""")}}"""
      case data: Type.Data if data.definition.isTuple =>
        s"""{"type":"array","prefixItems":[${data.args.map(schema(_)).mkString(",")}],"items":false,"minItems":${data.args.length}}"""
      case data: Type.Data if isCollection(data) =>
        entryOf(data) match
          case Some((_, value)) => s"""{"type":"object"${ifAny("additionalProperties", schema(value))}}"""
          case None             => s"""{"type":"array"${ifAny("items", schema(elementOf(data)))}}"""
      case data: Type.Data if !isRoot && root.contains(data) => """{"$ref":"#"}"""
      case data: Type.Data if isRoot                  => own(data)
      case data: Type.Data =>
        val name = names.getOrElse(data, {
          val short = data.show.map(c => if c < 128 && c.isLetterOrDigit then c else '_').mkString.replaceAll("_+$", "")
          val free = (short +: LazyList.from(2).map(i => s"$short$i")).find(name => name.nonEmpty && !reserved(name) && !names.values.exists(_ == name)).get
          names(data) = free
          schemas(free) = own(data)
          free
        })
        s"""{"$$ref":${quoted(s"$prefix$name")}}"""
      case Type.Unknown => "{}" // An error is known already.
      case other => throw IllegalArgumentException(s"$other has no form in JSON")

    private def ifAny(key: String, schema: String): String = if schema == "{}" then "" else s""","$key":$schema"""

    private def orNull(schema: String): String =
      val one = """^\{"type":"(\w+)"(.*)$""".r
      schema match
        case "{}"              => schema
        case one(name, others) => s"""{"type":["$name","null"]$others"""
        case _                 => s"""{"anyOf":[$schema,{"type":"null"}]}"""

    private def own(data: Type.Data): String =
      val definition = data.definition
      if definition.isRecord then fields(definition.cases.head, data, None)
      else if hasOnlyNames(definition) then
        // Other names are only accepted when reading, but a schema has to allow them too.
        definition.cases.flatMap(one => one.naming.name :: one.naming.aliases).map(quoted).mkString("""{"enum":[""", ",", "]}")
      else definition.cases.map(one => fields(one, data, Some(definition.tag))).mkString("""{"oneOf":[""", ",", "]}")

    private def fields(dataCase: DataCase, data: Type.Data, tag: Option[String]): String =
      val fields = dataCase.parameters.zip(dataCase.fieldTypes(data.args)).filterNot(_._1.naming.isSkipped)
      val tagged = tag.map { key =>
        val names = (dataCase.naming.name :: dataCase.naming.aliases).map(quoted)
        s"${quoted(key)}:${if names.length == 1 then s"""{"const":${names.head}}""" else names.mkString("""{"enum":[""", ",", "]}")}"
      }
      val properties = tagged.toList ++ (for (field, tpe) <- fields; name <- field.naming.name :: field.naming.aliases yield s"${quoted(name)}:${schema(FieldInFile.typeOf(field.naming, tpe))}")
      val required = tag.toList ++ fields.collect {
        case (field, tpe) if !field.hasDefault && !JsonCode.isOption(tpe) && field.naming.aliases.isEmpty => field.naming.name
      }
      val needed = if required.isEmpty then "" else required.map(quoted).mkString(""","required":[""", ",", "]")
      s"""{"type":"object","properties":{${properties.mkString(",")}}$needed}"""
