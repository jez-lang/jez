// The syntax of jez for editors. `src/main/scala/jez/syntax/Parser.scala` decides
// what is right. This accepts a little more, because an editor also has to show
// code that is wrong.

/// <reference types="tree-sitter-cli/dsl" />

// A higher number binds more tightly.
const LEVEL = {
  LAMBDA: -2,
  EXPRESSION: -1,
  NAME: 1,
  OR: 2,
  XOR: 3,
  AND: 4,
  EQUAL: 5,
  COMPARE: 6,
  CONS: 7,
  ADD: 8,
  MULTIPLY: 9,
  PREFIX: 10,
  POSTFIX: 11,
}

const comma = item => seq(item, repeat(seq(',', item)), optional(','))
const list = item => optional(comma(item))

module.exports = grammar({
  name: 'jez',

  word: $ => $.identifier,

  // `src/scanner.c` finds these.
  externals: $ => [
    $._line_end, // a line break that ends a statement
    $.block_comment,
    $._text, // in a string with single quotes on each side
    $._long_text, // in a string with three quotes on each side
    $._long_end,
    $._spread, // the `*` in `f(xs*)`
    $._excluded, // the `-` in `between a and b-`
    $._error, // never used, so it is only valid after a mistake
  ],

  extras: $ => [/\s/, $.line_comment, $.block_comment],

  conflicts: $ => [
    // `(a, b)` can be a tuple, or go on with `=>`.
    [$._simple, $.lambda_parameter],
    [$.placeholder, $.lambda_parameter],
    // `[...]` holds types or an index.
    [$._simple, $.type_name],
    [$._simple, $.type_name, $.lambda_parameter],
    [$.function_type, $.lambda_parameters],
    // `((x, y))` and `(Point(x, y))` can be values, or parameters that are taken apart.
    [$.type_name, $.path_pattern],
    [$.type_name, $.lambda_parameter, $._simple, $._target],
    [$._type, $.typed_pattern],
    [$.type_name, $._simple, $.path_pattern],
    [$._simple, $.negative_number],
    [$.lambda_parameter, $._target],
    [$._simple, $._target],
    [$.lambda_parameter, $._simple, $._target],
    [$.unit, $.tuple_pattern],
    [$.placeholder, $.wildcard],
    [$.lambda_parameter, $.placeholder, $.wildcard],
    [$._simple, $.constructor_pattern],
    [$._simple, $.path_pattern],
    // `unit mile = 1609.344m`, where `unit` is a name everywhere else.
    [$._simple, $.unit_definition],
    // `5 miles` can go on as in `5 max 6`.
    [$._simple, $.quantity],
  ],

  rules: {
    source_file: $ => optional($._statements),

    line_comment: _ => token(seq('//', /[^\n]*/)),

    _statements: $ => choice(
      repeat1(';'),
      seq(repeat(';'), $._statement, repeat(seq($._separator, $._statement)), optional($._separator)),
    ),
    _separator: $ => choice($._line_end, repeat1(';')),
    _statement: $ => choice($._definition, $._expression),

    // Definitions

    _definition: $ => choice(
      $.import,
      $.value_definition,
      $.function_definition,
      $.type_definition,
      $.unit_definition,
      $.record_definition,
      $.class_definition,
      $.trait_definition,
      $.enum_definition,
      $.object_definition,
      $.extension_definition,
    ),

    import: $ => seq('import', $.identifier, repeat(seq('.', $.identifier)), choice(
      seq('.', '*'),
      seq('.', '{', comma(choice('*', $.renamed, $.identifier)), '}'),
      seq('.', $.renamed),
      seq('.', $.identifier),
    )),
    renamed: $ => seq(field('name', $.identifier), 'as', field('alias', choice($.identifier, '_'))),

    annotation: $ => prec.right(seq('@', field('name', $.identifier), optional($.arguments))),
    _start: $ => repeat1(choice($.annotation, $.modifier)),
    modifier: _ => choice('private', 'override', 'infix', 'weak'),

    value_definition: $ => seq(
      optional($._start), choice('vl', 'mt'), field('name', $._target), optional(seq(':', field('type', $._type))),
      '=', field('value', $._expression),
    ),

    function_definition: $ => seq(
      optional($._start), 'fn', field('name', choice($.identifier, $.operator_name)),
      optional($.type_parameters), optional($.parameters),
      choice(
        seq(':', field('result', $._type), optional(seq('=', field('body', $._expression)))),
        field('body', $.block),
      ),
    ),
    operator_name: _ => choice('+', '-', '*', '/', '%', '==', '<', '>', '<=', '>=', seq('[', ']'), seq('[', ']', '=')),

    parameters: $ => seq('(', list($.parameter), ')'),
    parameter: $ => seq(
      optional($._start), optional(choice('vl', 'mt')), field('name', $.identifier), ':', optional('=>'),
      field('type', $._type), optional('*'), optional(seq('=', field('default', $._expression))),
    ),

    type_parameters: $ => seq('[', comma($.type_parameter), ']'),
    type_parameter: $ => seq(optional(choice('in', 'out')), field('name', $.identifier), optional(seq(':', $._named_type))),

    type_definition: $ => seq(
      optional($._start), 'type', field('name', $.identifier), optional($.type_parameters), '=', field('type', $._type),
    ),
    unit_definition: $ => prec.dynamic(1, seq(
      optional($._start), alias($.identifier, 'unit'), field('name', $.identifier), '=', field('size', $._expression),
    )),
    record_definition: $ => seq(
      optional($._start), 'record', field('name', $.identifier), optional($.type_parameters), $.parameters,
      optional($.parents), optional($.body),
    ),
    class_definition: $ => seq(
      optional($._start), 'class', field('name', $.identifier), optional($.type_parameters), optional($.parameters),
      optional($.parents), optional($.body),
    ),
    trait_definition: $ => seq(
      optional($._start), 'trait', field('name', $.identifier), optional($.type_parameters),
      optional($.parents), optional($.body),
    ),
    enum_definition: $ => seq(
      optional($._start), 'enum', field('name', $.identifier), optional($.type_parameters), optional($.parameters),
      optional($.parents), $.enum_body,
    ),
    // Without a name, it belongs to the type around it.
    object_definition: $ => choice(
      seq(optional($._start), 'object', field('name', $.identifier), optional($.parents), optional($.body)),
      seq('object', $.body),
    ),
    extension_definition: $ => seq(
      'extension', optional($.type_parameters), '(', $.parameter, ')', optional($.parents), $.body,
    ),

    parents: $ => seq('extends', $._named_type, repeat(seq(',', $._named_type))),
    body: $ => seq('{', optional($._statements), '}'),
    enum_body: $ => seq(
      '{', repeat(';'),
      optional(seq($._member, repeat(seq($._separator, $._member)), optional($._separator))), '}',
    ),
    _member: $ => choice($._statement, $.enum_cases),
    enum_cases: $ => seq(optional($._start), 'case', $.enum_case, repeat(seq(',', $.enum_case))),
    enum_case: $ => seq(field('name', $.identifier), optional($.parameters), optional(seq('extends', $.type_name, $.arguments))),

    // Types

    _type: $ => choice($.function_type, $._plain_type),
    _plain_type: $ => choice($._named_type, $.tuple_type, $._grouped_type, $.optional_type),
    _named_type: $ => choice($.type_name, $.generic_type),
    type_name: $ => prec.right(seq($.identifier, repeat(seq('.', $.identifier)))),
    generic_type: $ => seq($.type_name, '[', comma(choice($._type, $.measured_unit)), ']'),
    // As in `Quantity[km/h]`. A unit without `/` and `*` looks like the name of a type.
    measured_unit: $ => seq($.identifier, repeat1(seq(choice('/', '*'), $.identifier))),
    tuple_type: $ => seq('(', $._type, ',', comma($._type), ')'),
    _grouped_type: $ => seq('(', $._type, optional(','), ')'),
    optional_type: $ => seq($._plain_type, '+'),
    function_type: $ => prec.right(seq(
      choice($._plain_type, seq('(', ')')), '=>', field('result', $._type),
    )),

    // Expressions

    _expression: $ => choice(
      $.lambda, $.if, $.while, $.repeat, $.for, $.match, $.assignment, $._operand,
    ),

    lambda: $ => prec.right(LEVEL.LAMBDA, seq($._lambda_start, field('body', $._expression))),
    _lambda_start: $ => seq(field('parameters', choice(alias($._single_parameter, $.lambda_parameter), $.lambda_parameters)), '=>'),
    _single_parameter: $ => prec(1, choice($.identifier, '_')),
    lambda_parameters: $ => seq('(', list($.lambda_parameter), ')'),
    lambda_parameter: $ => choice(
      seq(choice(field('name', $.identifier), '_'), optional(seq(':', field('type', $._type)))),
      $.constructor_pattern, $.tuple_pattern,
    ),

    if: $ => prec.right(LEVEL.EXPRESSION, seq(
      'if', '(', field('condition', $._expression), ')', field('then', $._expression),
      optional(seq('else', field('else', $._expression))),
    )),
    while: $ => prec.right(LEVEL.EXPRESSION, seq('while', '(', field('condition', $._expression), ')', field('body', $._expression))),
    repeat: $ => prec.right(LEVEL.EXPRESSION, seq('repeat', '(', field('count', $._expression), ')', field('body', $._expression))),
    // In 'if (a) for (…) b else c', the 'else' really belongs to the 'if'. Colors don't depend on it.
    for: $ => prec.right(LEVEL.EXPRESSION, seq(
      'for', '(', comma($.source), ')', optional('yield'), field('body', $._expression),
      optional(seq('else', field('else', $._expression))),
    )),
    // `i, x : xs` takes pairs apart.
    source: $ => seq(field('name', $._target), repeat(seq(',', field('name', $._target))), ':', field('values', $._operand), repeat(choice($.guard, $.ending))),
    guard: $ => seq('if', $._operand),
    ending: $ => seq('while', $._operand),

    match: $ => prec.left(LEVEL.EXPRESSION, seq(field('value', choice($._operand, $.match)), 'match', $.cases)),
    cases: $ => seq('{', repeat1($.case), '}'),
    case: $ => seq('case', field('pattern', $._any_pattern), optional($.guard), '=>', optional($._statements)),

    assignment: $ => prec.right(LEVEL.EXPRESSION, seq(
      field('left', $._operand), field('operator', choice('=', '+=', '-=', '*=', '/=', '%=')), field('right', $._expression),
    )),

    _operand: $ => choice($.infix, $.between, $.prefix, $._postfix),

    infix: $ => {
      const left = (level, operator) => prec.left(level, seq(
        field('left', $._operand), field('operator', operator), field('right', $._operand)))
      return choice(
        left(LEVEL.NAME, $.identifier),
        left(LEVEL.OR, choice('||', '|')),
        left(LEVEL.XOR, '^'),
        left(LEVEL.AND, choice('&&', '&')),
        left(LEVEL.EQUAL, choice('==', '!=')),
        left(LEVEL.COMPARE, choice('<', '>', '<=', '>=', '<<', '>>', '>>>', 'in')),
        prec.right(LEVEL.CONS, seq(field('left', $._operand), field('operator', '::'), field('right', $._operand))),
        left(LEVEL.ADD, choice('+', '-', '->')),
        left(LEVEL.MULTIPLY, choice('*', '/', '%')),
      )
    },
    between: $ => prec.left(LEVEL.COMPARE, seq($._operand, 'between', $.bound, 'and', $.bound)),
    bound: $ => prec.right(LEVEL.COMPARE, seq(optional('+'), $._operand, optional(alias($._excluded, '-')))),
    prefix: $ => prec(LEVEL.PREFIX, seq(field('operator', choice('-', '!', '~')), $._operand)),

    _postfix: $ => choice($.select, $.call, $.brackets, $.pass_up, $._simple),
    select: $ => prec.left(LEVEL.POSTFIX, seq(field('value', $._postfix), '.', field('name', $.identifier))),
    call: $ => prec.left(LEVEL.POSTFIX, seq(field('function', $._postfix), choice($.arguments, $._block))),
    brackets: $ => prec.left(LEVEL.POSTFIX, seq(field('value', $._postfix), '[', choice(
      prec.dynamic(1, comma(choice($._expression, $.slice))), alias($._types, $.types)), ']')),
    _types: $ => comma($._type),
    slice: $ => choice(
      seq(optional($._expression), ':', optional($._expression), optional(seq(':', optional($._expression)))),
      seq('::', optional($._expression)),
      seq($._expression, '::'),
    ),
    pass_up: $ => prec.left(LEVEL.POSTFIX, seq($._postfix, '?')),
    arguments: $ => seq('(', list(choice($._argument, $.comprehension)), ')'),
    _argument: $ => seq($._expression, optional(alias($._spread, '*'))),
    // `x * 2 for x : xs`. Every comma after the first `for` stands in front of another source.
    comprehension: $ => prec.right(seq(field('body', $._expression), 'for', $.source, repeat(seq(choice(',', 'for'), $.source)))),

    _simple: $ => choice(
      $.identifier, $.this, $.placeholder, $.number, $.character, $.string, $.boolean,
      $.quantity, $.unit, $.group, $.tuple, $._block,
    ),
    // With a unit of the program.
    quantity: $ => prec.dynamic(-1, seq($.number, field('unit', $.identifier))),
    this: _ => 'this',
    boolean: _ => choice('true', 'false'),
    placeholder: _ => '_',
    unit: _ => seq('(', ')'),
    group: $ => seq('(', $._expression, optional(','), ')'),
    tuple: $ => seq('(', $._expression, ',', comma($._expression), ')'),

    _block: $ => choice($.block, $.function_block, alias($.cases, $.case_block)),
    block: $ => seq('{', optional($._statements), '}'),
    function_block: $ => prec(1, seq('{', $._lambda_start, optional($._statements), '}')),

    // Patterns

    _any_pattern: $ => choice($._pattern, $.either_pattern),
    either_pattern: $ => seq($._pattern, repeat1(seq('|', $._pattern))),
    _pattern: $ => choice($.typed_pattern, alias($._typed_cons, $.cons_pattern), $._target),
    _typed_cons: $ => prec.right(1, choice(seq($.typed_pattern, '::', $._pattern), seq($._target, '::', $.typed_pattern))),
    typed_pattern: $ => seq(field('name', choice($.identifier, '_')), ':', field('type', $._plain_type)),
    // What can stand after `vl` and in `for (`.
    _target: $ => choice(
      $.identifier, $.wildcard, $.path_pattern, $.constructor_pattern, $.alias_pattern, $.cons_pattern, $.tuple_pattern,
      $.number, $.negative_number, $.character, $.string, $.boolean,
    ),
    wildcard: _ => '_',
    negative_number: $ => seq('-', $.number),
    path_pattern: $ => prec.right(seq($.identifier, repeat1(seq('.', $.identifier)))),
    constructor_pattern: $ => seq(
      field('name', choice($.identifier, $.path_pattern)), '(', list(seq($._any_pattern, optional('*'))), ')',
    ),
    alias_pattern: $ => prec(2, seq(field('name', $.identifier), '@', $._target)),
    cons_pattern: $ => prec.right(1, seq($._target, '::', $._target)),
    tuple_pattern: $ => seq('(', list($._any_pattern), ')'),

    // Names and values

    identifier: _ => token(choice(/[\p{L}_][\p{L}\p{Nd}_]*/, /`[\p{L}\p{Nd}_\- ]+`/)),
    // With a unit, as in `10s`, `20km/h` and `1 day`. Only words can have a space in front of them.
    number: _ => /0[xX][0-9A-Fa-f_]+L?|[0-9][0-9_]*(\.[0-9][0-9_]*)?([eE][+-]?[0-9][0-9_]*)?(L|f|[a-eg-zA-KM-Z\u00b5\u03bc\u03a9][\p{L}0-9]*([/*]\p{L}[\p{L}0-9]*)*|[ \t]+((nano|micro|milli)?seconds?|minutes?|hours?|days?|weeks?|months?|years?|(kilo|centi|milli)?meters?|(kilo)?grams?|liters?|bytes?|degrees?|radians?))?/,
    character: _ => /'(\\u+[0-9A-Fa-f]{4}|\\.|[^'\\\n])'/,

    string: $ => choice(
      seq('"', repeat(choice($._text, $.escape, $._inserted)), token.immediate('"')),
      seq('"""', repeat(choice($._long_text, alias($._long_escape, $.escape), $._inserted)), alias($._long_end, '"""')),
    ),
    escape: _ => token.immediate(/\\(u+[0-9A-Fa-f]{4}|[ntrbf"'\\$])/),
    _long_escape: _ => token.immediate('\\$'),
    _inserted: $ => choice($.inserted_name, $.inserted),
    inserted_name: $ => seq(token.immediate('$'), alias(token.immediate(/[\p{L}_][\p{L}\p{Nd}_]*/), $.identifier)),
    // In a pattern, a hole can have one of its own. Most of them look like expressions.
    inserted: $ => seq(token.immediate('${'), choice($._expression, $.alias_pattern), '}'),
  },
})
