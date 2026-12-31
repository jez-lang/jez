"""Shows the values of jez programs in lldb as jez would write them.

`jez debug` loads this file. Elsewhere, 'command script import <this file>' does, before or after the program is chosen.
A program of 'jez build --debug' describes its types in the variable 'jez_debug_types', as JSON.
"""

import json
import struct

NUMBERS = ("whole", "unsigned", "decimal", "bool", "char")
MOST_ELEMENTS = 100
MOST_CHARACTERS = 1000
MOST_DEPTH = 8
MOST_LENGTH = 2000


class Unreadable(Exception):
    """The memory has no value of this type, as before the line that gives a variable its value."""


class Reader:
    """Reads values of the types in `types` with `memory`, which gets an address and a size and returns bytes."""

    def __init__(self, types, memory):
        self.types = types
        self.memory = memory
        self.by_name = {one["name"]: number for number, one in enumerate(types)}

    def read(self, address, size):
        found = self.memory(address, size) if address > 0 else None
        if found is None or len(found) != size:
            raise Unreadable()
        return found

    def whole(self, address, size, signed=False):
        return int.from_bytes(self.read(address, size), "little", signed=signed)

    def reference(self, address):
        """The address of data on the heap."""
        found = self.whole(address, 8)
        if found == 0 or found % 2 != 0:
            raise Unreadable()
        return found

    def text(self, address):
        data = self.reference(address)
        size = self.whole(data + 8, 4, signed=True)
        if size < 0:
            raise Unreadable()
        shown = self.read(data + 16, min(size, MOST_CHARACTERS * 4)).decode("utf-8", "replace") if size > 0 else ""
        return shown[:MOST_CHARACTERS], len(shown) > MOST_CHARACTERS or size > MOST_CHARACTERS * 4

    def elements(self, tpe, address):
        """The number of elements in an array, and where the first one is."""
        data = self.reference(address)
        size = self.whole(data + 8, 4, signed=True)
        if size < 0 or size > self.whole(data + 12, 4, signed=True):
            raise Unreadable()
        return size, data + 16

    def case_of(self, tpe, address):
        """The case that data has, and where its fields start."""
        kind, *rest = tpe["choice"]
        count = len(tpe["cases"])
        if kind == "box":
            found = self.whole(address, 8)
            if found % 2 == 1:
                index, start = found >> 1, 0
            else:
                index, start = self.whole(self.reference(address) + 4, 4) - rest[0], found
        elif kind == "index":
            index, start = self.whole(address + rest[0], rest[1]), address
        elif kind == "value":
            full, offset, size, used = rest
            # A reference that stands for a case is an odd number.
            found = self.whole(address + offset, size or 8)
            other = (found - used) if size else ((found >> 1) - used if found % 2 == 1 else -1)
            index = (other if other < full else other + 1) if 0 <= other < count - 1 else full
            start = address
        else:
            index, start = 0, address
        if not 0 <= index < count:
            raise Unreadable()
        return tpe["cases"][index], start

    def parts(self, number, address, most=MOST_ELEMENTS):
        """What is in a value, as names, types and addresses, and how many parts there are."""
        tpe = self.types[number]
        if tpe["kind"] == "array":
            size, start = self.elements(tpe, address)
            element = tpe["element"]
            step = self.types[element]["size"]
            return [("[%d]" % index, element, start + index * step) for index in range(min(size, most))], size
        if "cases" not in tpe:
            return [], 0
        case, start = self.case_of(tpe, address)
        fields = [(name, one, start + offset) for name, one, offset in case["fields"]]
        if tpe["kind"] == "wrapper" and fields[0][0] not in ("_items", "_table"):
            return fields, 1
        if tpe["kind"] == "trait":
            # The type behind it decides.
            return self.parts(fields[0][1], address, most) if fields else ([], 0)
        names = [name for name, _, _ in fields]
        if names == ["_items"]:
            return self.parts(fields[0][1], fields[0][2], most)
        if names == ["_table"]:
            keys, values, size = self.table(fields[0][1], fields[0][2], most)
            if not self.is_map(tpe):
                return keys, size
            return [(self.show(key, at), value, place) for (_, key, at), (_, value, place) in zip(keys, values)], size
        if names == ["_head", "_tail"]:
            return self.linked(number, address, most)
        return fields, len(fields)

    def table(self, number, address, most):
        fields = {name: (one, at) for name, one, at in self.parts(number, address)[0]}
        if "_keys" not in fields:
            raise Unreadable()
        keys, size = self.parts(*fields["_keys"], most)
        values = self.parts(*fields["_values"], most)[0] if "_values" in fields else []
        return keys, values, size

    def linked(self, number, address, most):
        """The elements of a list. The number of those after the first `most` is not known."""
        found = []
        while len(found) <= most:
            case, start = self.case_of(self.types[number], address)
            if not case["fields"]:
                break
            (_, element, head), (_, number, tail) = case["fields"]
            found.append(("[%d]" % len(found), element, start + head))
            address = start + tail
        return found[:most], len(found)

    @staticmethod
    def is_map(tpe):
        name = tpe["name"].split("[")[0]
        return "Map" in name or "Counter" in name or "Cache" in name

    def show(self, number, address, depth=0):
        """A value as jez would write it in the source, as far as possible."""
        tpe = self.types[number]
        kind = tpe["kind"]
        if kind in ("whole", "unsigned"):
            return str(self.whole(address, tpe["size"], kind == "whole"))
        if kind == "bool":
            return "true" if self.whole(address, 1) & 1 else "false"
        if kind == "char":
            return "'%s'" % chr(min(self.whole(address, 4), 0x10FFFF))
        if kind == "decimal":
            form = {2: "<e", 4: "<f", 8: "<d"}[tpe["size"]]
            value = struct.unpack(form, self.read(address, tpe["size"]))[0]
            return "%.9g" % value if tpe["size"] < 8 else repr(value)
        if kind == "text":
            text, is_cut = self.text(address)
            for character, escape in (("\\", "\\\\"), ('"', '\\"'), ("\n", "\\n"), ("\t", "\\t"), ("\r", "\\r")):
                text = text.replace(character, escape)
            return '"%s%s"' % (text, "…" if is_cut else "")
        if kind == "other":
            return "()" if tpe["name"] == "Unit" else "<%s>" % tpe["name"]
        if depth >= MOST_DEPTH:
            return "…"
        name = tpe["name"].split("[")[0]
        fields = None
        if kind != "array":
            case, _ = self.case_of(tpe, address)
            fields = case["fields"]
            if kind == "trait":
                return self.show(fields[0][1], address, depth) if fields else "<%s>" % tpe["name"]
            if kind == "enum":
                name = case["name"]
                if name in ("Nil", "_Cons"):
                    name = "List"
                elif not fields:
                    return name
            if tpe["name"].startswith("("):
                name = ""
        parts, size = self.parts(number, address)
        is_map = fields is not None and [one[0] for one in fields] == ["_table"] and self.is_map(tpe)
        shown = []
        length = 0
        for label, one, at in parts:
            if length > MOST_LENGTH:
                break
            value = self.show(one, at, depth + 1)
            if is_map:
                value = "%s -> %s" % (label, value)
            elif kind == "class" and not label.startswith("["):
                value = "%s = %s" % (label, value)
            shown.append(value)
            length += len(value)
        if len(shown) < size:
            shown.append("…")
        return "%s(%s)" % (name, ", ".join(shown))


# What follows needs lldb.

_descriptions = {}
_debugger = None


def _description(module):
    """The types of a program, or None if this isn't a program of jez for debuggers."""
    key = module.GetUUIDString() or str(module.GetFileSpec())
    if key not in _descriptions:
        symbol = module.FindSymbol("jez_debug_types")
        found = None
        if symbol.IsValid():
            import lldb

            start = symbol.GetStartAddress()
            error = lldb.SBError()
            # It ends with a zero, and what follows it in the section doesn't matter.
            section = start.GetSection()
            data = section.GetSectionData(start.GetOffset(), section.GetByteSize() - start.GetOffset())
            text = data.GetString(error, 0)
            if error.Success() and text:
                found = json.loads(text)
        if found is None:
            return None
        _descriptions[key] = found
    return _descriptions[key]


def _program(target):
    for module in target.module_iter():
        types = _description(module)
        if types is not None:
            return module, types
    return None, None


def _place(value):
    """The module, a reader, the number of the type and the address of a value."""
    import lldb

    value = value.GetNonSyntheticValue()
    module, types = _program(value.GetTarget())
    process = value.GetProcess()

    def memory(address, size):
        error = lldb.SBError()
        found = process.ReadMemory(address, size, error)
        return found if error.Success() else None

    reader = Reader(types or [], memory)
    address = value.GetLoadAddress()
    number = reader.by_name.get(value.GetType().GetName())
    return module, reader, number, None if address == lldb.LLDB_INVALID_ADDRESS else address


def recognizes(tpe, _):
    """Whether this file shows values of a type. lldb is good at numbers itself."""
    import lldb

    if tpe.GetTypeClass() not in (lldb.eTypeClassTypedef, lldb.eTypeClassStruct):
        return False
    # A type doesn't always tell its module.
    types = _program(_debugger.GetSelectedTarget())[1] if _debugger else None
    return types is not None and any(one["name"] == tpe.GetName() and one["kind"] not in NUMBERS for one in types)


def summary(value, _):
    _, reader, number, address = _place(value)
    if number is None or address is None:
        return ""
    try:
        return reader.show(number, address)
    except Unreadable:
        return "<no value yet>"


class Children:
    """The parts of a value, such as the elements of a vector or the fields of the case that data has."""

    def __init__(self, value, _):
        self.value = value
        self.parts = []

    def update(self):
        self.parts = []
        self.module, self.reader, number, address = _place(self.value)
        if number is not None and address is not None:
            try:
                self.parts = self.reader.parts(number, address)[0]
            except Unreadable:
                pass
        return False

    def num_children(self):
        return len(self.parts)

    def has_children(self):
        return len(self.parts) > 0

    def get_child_index(self, name):
        for index, part in enumerate(self.parts):
            if part[0] == name:
                return index
        return -1

    def get_child_at_index(self, index):
        if not 0 <= index < len(self.parts):
            return None
        label, number, address = self.parts[index]
        name = self.reader.types[number]["name"]
        for tpe in self.module.FindTypes(name):
            if tpe.GetName() == name:
                return self.value.CreateValueFromAddress(label, address, tpe)
        return None


class Stopped:
    """Goes to the line that made the program stop, instead of the code of the library that ended it."""

    def __init__(self, target, extra_args, _):
        pass

    def handle_stop(self, context, stream):
        thread = context.GetThread()
        if thread.IsValid() and thread.GetFrameAtIndex(0).GetFunctionName() == "jez_stopped":
            for frame in thread:
                entry = frame.GetLineEntry()
                if entry.IsValid() and entry.GetLine() > 0:
                    thread.SetSelectedFrame(frame.GetFrameID())
                    stream.Print("The program stopped at %s:%d\n" % (entry.GetFileSpec().GetFilename(), entry.GetLine()))
                    break
        return True


def __lldb_init_module(debugger, _):
    import lldb

    global _debugger
    _debugger = debugger
    name = __name__
    for command in (
        "type summary add --no-value --python-function %s.summary --recognizer-function %s.recognizes" % (name, name),
        "type synthetic add --python-class %s.Children --recognizer-function %s.recognizes" % (name, name),
        'type format add --format "unsigned decimal" Byte',
        "type format add --format decimal SByte",
        "breakpoint set --name jez_stopped --breakpoint-name jez",
        "target stop-hook add -P %s.Stopped" % name,
    ):
        # The answers would only be about numbers of breakpoints.
        answer = lldb.SBCommandReturnObject()
        debugger.GetCommandInterpreter().HandleCommand(command, answer)
        if not answer.Succeeded() and "recognizer" in command and "summary" in command:
            print("This lldb is too old to show values as jez writes them. Version 17 or newer can do that.")
