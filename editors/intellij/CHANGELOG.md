# Changes

## Next

- The debugger works: **Debug** in the menu of the arrow next to `main` or a test. This needs jez 0.10.
- A new icon

## 0.9.0

- With jez 0.9: completion of fields that stand alone, as in `people.map(name)`, and of `@text`, `@noAllocation` and `@noWaiting`

## 0.8.0

- On Windows, the plugin finds `jez.exe` and `jez.cmd`

## 0.7.0

- Nothing new here. The number follows the one of jez.

## 0.6.0

- With jez 0.6: renaming a unit of your own, such as `k`, no longer changes `km`

## 0.5.0

- Colors for units: `10s`, `200m`, `5 miles`, `20km/h` and `unit mile = 1609.344m`
- `between` and `and` in `x between a and b` are keywords
- With jez 0.5: completion and explanations for `@unit`, `@inverse`, `@open` and `@close`

## 0.4.0

- Two fixes for a `Result` that nothing looks at: pass the error on with `?`, or ignore it with `vl _ =`

## 0.3.0

- Colors for types, traits, cases, functions, parameters, fields and changeable variables, which **Settings | Editor | Color Scheme | jez** can change
- Two spaces for each level, also when a file type made by hand had `.jez` files: the plugin offers to take them over
- Folding of blocks, comments and imports
- Without the `jez` command, a message links to the page that tells how to install it.
