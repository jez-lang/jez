# Changes

## Next

- The debugger works, with **debugger: start** in the command palette. This needs jez 0.10.
- Reads several indexes with a slice, such as `t[0, 1:3]`.
- Reads names with `@` in the holes of a pattern, such as `case "${all @ "a$rest"}!"`.

## 0.9.0

- Reads functions without a result type, such as `fn f() { … }`.

## 0.8.0

- Nothing new here. The number follows the one of jez.

## 0.7.0

- Nothing new here. The number follows the one of jez.

## 0.6.0

- With jez 0.6: renaming a unit of your own, such as `k`, no longer changes `km`

## 0.5.0

- Colors for units: `10s`, `200m`, `5 miles`, `Quantity[km/h]` and `unit mile = 1609.344m`

## 0.4.0

- Two fixes for a `Result` that nothing looks at: pass the error on with `?`, or ignore it with `vl _ =`

## 0.3.0

- The first version in the store
- Without the `jez` command, the message links to the page that tells how to install it.
