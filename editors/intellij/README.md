# jez for IntelliJ IDEA

Knows `.jez` files and `project.jp`, and builds, runs and tests programs and projects. It also shows errors, types and definitions, completes and renames names, offers fixes, and formats the code. The `jez` command does the work, so [install it](https://jez-lang.github.io/jez/start/first-program/) too. It has to be on your `PATH` or at `~/.local/bin/jez`, or in **Settings | Languages & Frameworks | jez**.

Each [release](https://github.com/jez-lang/jez/releases) has the plugin as `jez-intellij-….zip`. To build it from this folder, you need Python, IntelliJ IDEA 2026.3 or newer, and a JDK that is at least as new as the Java in it, which is 25 for 2026.3:

```bash
python3 package.py
```

If IntelliJ IDEA isn't in `/Applications`, name its folder: `python3 package.py /path/to/idea`.

Then choose **Settings | Plugins | ⚙ | Install Plugin from Disk…**, and pick the file. If you have version 0.2.0 or older, uninstall it first, because it had another ID.

If you have added a file type for jez by hand, the plugin asks whether it can take over its files. IntelliJ IDEA prefers a file type of your own in **Settings | Editor | File Types** to that of a plugin.

## What it can do

- **New project:** choose **jez** in **File | New | Project**. This makes the same files as `jez new`.
- **Run:** the arrow next to `fn main` runs the file, and the one next to `name` in `project.jp` the project. The context menu of a file or of the project's folder does the same.
- **Debug:** the same menus have **Debug**, which stops at breakpoints.
- **Test:** the arrow next to `@test` runs that test, and all others whose name contains its name. The context menu of a file runs all its tests.
- **Build:** **Build | Build Project** calls `jez build`, or `jez check` for a project without a program. This is for the folder that you have opened, if it has a `project.jp`.
- **Run configurations** have the arguments, the variables, the folder and `--release`.
- **Colors:** change them in **Settings | Editor | Color Scheme | jez**.
- Places in the output, such as `src/main.jez:3:9`, are links.
- For the format on each save, turn on **Settings | Tools | Actions on Save | Reformat code**.

After a new version of the compiler, restart the language server: click the jez icon at the bottom right of the window.

## How it is made

`JezLexer.java` splits the files for the colors, so a new keyword has to be added there. `JezColors.java` has the kinds of colors, and `resources/colors` their usual values. `JezServer.java` starts `jez lsp`, `JezRun*.java` are the run configurations, `JezDebug.java` connects to `jez debug --adapter`, and `JezBuildRunner.java` is behind **Build Project**.
