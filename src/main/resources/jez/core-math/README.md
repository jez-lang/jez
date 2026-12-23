The files in the folders here come from [CORE-MATH](https://core-math.gitlabpages.inria.fr/), commit `441f0ee772d5643ff21b223ebdaf320505302694`, folders `src/binary64` and `src/binary32`. They are unchanged. `LICENSE` is their license (MIT).

Each function `cr_<name>` gives the `double` that is closest to the exact result, so it gives the same on every system. `cr_<name>f` does that for `float`. A program is linked only with the files of the functions that it calls. They need `-ffp-contract=on` or `off`.

On x86-64, `Clang.scala` compiles some of them twice, the second time after `../fma.h` for processors with AVX2 and FMA. Both give the same results. `benchmarks/math` measures which ones gain from that.
