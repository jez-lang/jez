# jez for Zed

Colors jez code, lists its definitions in the outline, and knows its brackets, comments and indentation. It doesn't show errors or complete names yet.

To install it, choose **zed: install dev extension** in the command palette of Zed, and pick this folder. Zed then downloads the grammar from GitHub and builds it. The first time, it also downloads the compiler it needs for that.

The grammar is in [`../tree-sitter-jez`](../tree-sitter-jez). `extension.toml` names the commit that Zed takes it from. So after a change to the grammar has been pushed, put its commit there.
