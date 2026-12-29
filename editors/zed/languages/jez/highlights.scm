; A later pattern wins over an earlier one.

(identifier) @variable

((identifier) @type
  (#match? @type "^_*\\p{Lu}"))

(type_name (identifier) @type)
(type_parameter name: (identifier) @type)
(select name: (identifier) @property)
((select name: (identifier) @type)
  (#match? @type "^_*\\p{Lu}"))

(parameter name: (identifier) @variable.parameter)
(lambda_parameter (identifier) @variable.parameter)
(arguments (assignment left: (identifier) @variable.parameter))

(call function: (identifier) @function)
(call function: (select name: (identifier) @function))
(call function: (brackets value: (identifier) @function))
(call function: (brackets value: (select name: (identifier) @function)))
((call function: [
  (identifier) @type
  (select name: (identifier) @type)
  (brackets value: (identifier) @type)
])
  (#match? @type "^_*\\p{Lu}"))
(infix operator: (identifier) @function)

(function_definition name: (_) @function)
(type_definition name: (identifier) @type)
(unit_definition "unit" @keyword name: (identifier) @number)
(measured_unit (identifier) @type)
(record_definition name: (identifier) @type)
(class_definition name: (identifier) @type)
(trait_definition name: (identifier) @type)
(enum_definition name: (identifier) @type)
(object_definition name: (identifier) @type)
(enum_case name: (identifier) @type)
(annotation "@" @attribute name: (identifier) @attribute)

[
  "vl" "mt" "fn" "type" "record" "class" "trait" "enum" "object" "extension" "extends"
  "if" "else" "match" "case" "for" "yield" "while" "repeat" "import" "as" "in" "out" "between" "and"
] @keyword
(modifier) @keyword
(this) @variable.special
((identifier) @variable.special
  (#eq? @variable.special "super"))

[
  "=" "+=" "-=" "*=" "/=" "%=" "=>" "->" "+" "-" "*" "/" "%" "==" "!=" "<" ">" "<=" ">="
  "&&" "||" "&" "|" "^" "~" "!" "<<" ">>" ">>>" "::" "?"
] @operator

["(" ")" "[" "]" "{" "}"] @punctuation.bracket
["," "." ":" ";"] @punctuation.delimiter

(number) @number
(quantity unit: (identifier) @number)
(boolean) @boolean
(character) @string
(string) @string
(escape) @string.escape
(inserted_name "$" @punctuation.special)
(inserted "${" @punctuation.special "}" @punctuation.special)

[(line_comment) (block_comment)] @comment
