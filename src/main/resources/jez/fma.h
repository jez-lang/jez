// What follows is compiled for x86-64 processors with AVX2 and FMA (2013 and
// later), and may only run if 'JEZ_HAS_FMA'. CORE-MATH looks at these macros.
#pragma clang attribute push(__attribute__((target("arch=x86-64-v3"))), apply_to = function)
#ifndef __AVX__
#define __AVX__ 1
#endif
#ifndef __SSE4_1__
#define __SSE4_1__ 1
#endif
#define JEZ_HAS_FMA (__builtin_cpu_supports("avx2") && __builtin_cpu_supports("fma"))
