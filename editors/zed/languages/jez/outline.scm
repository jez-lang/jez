(function_definition (modifier)* @context "fn" @context name: (_) @name) @item
(type_definition (modifier)* @context "type" @context name: (_) @name) @item
(unit_definition (modifier)* @context "unit" @context name: (_) @name) @item
(record_definition (modifier)* @context "record" @context name: (_) @name) @item
(class_definition (modifier)* @context "class" @context name: (_) @name) @item
(trait_definition (modifier)* @context "trait" @context name: (_) @name) @item
(enum_definition (modifier)* @context "enum" @context name: (_) @name) @item
(object_definition (modifier)* @context "object" @context name: (_) @name) @item
(object_definition "object" @name . (body)) @item
(extension_definition "extension" @context (parameter type: (_) @name)) @item
(enum_cases "case" @context (enum_case name: (_) @name)) @item
(source_file (value_definition (modifier)* @context ["vl" "mt"] @context name: (_) @name) @item)
(body (value_definition (modifier)* @context ["vl" "mt"] @context name: (_) @name) @item)
