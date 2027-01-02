// What C can use in a project with 'c = 1' in its 'project.jp'. A function there such as
//
//     private fn checksum(data: Vector[Byte]): Long = _native
//
// of the project 'tally' is this one in C:
//
//     int64_t tally_checksum(const JezVector *data) { ... }
//
// Int is int32_t, Long is int64_t, Float, Double and Bool are float, double and bool, and the others are below.
// What a function gets stays valid until it returns, and it can't change it. What it returns belongs to jez then, and
// it has to be new each time. Two calls of the same 'Future' can run on different threads.
#ifndef JEZ_C_H
#define JEZ_C_H

#define JEZ_C 1

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#pragma GCC visibility push(hidden)

// A String. Its bytes are UTF-8, and there is no zero after them. 'jez_c_text_to_c' makes a copy with one, for 'free'.
typedef struct JezText JezText;
const char *jez_c_text_start(const JezText *text);
int64_t jez_c_text_size(const JezText *text);
char *jez_c_text_to_c(const JezText *text);

// Makes a String to return. What isn't UTF-8 becomes U+FFFD.
JezText *jez_c_new_text(const char *bytes, int64_t size);

// A Vector of Byte, Int, Long, Float or Double, whose elements are int8_t, int32_t, int64_t, float or double. The size
// is the number of elements.
typedef struct JezVector JezVector;
const void *jez_c_vector_start(const JezVector *vector);
int64_t jez_c_vector_size(const JezVector *vector);

// Makes a Vector to return, such as 'jez_c_new_vector(3, sizeof(double))'. Its elements have no values before C writes
// them to 'jez_c_new_vector_start'.
typedef struct JezNewVector JezNewVector;
JezNewVector *jez_c_new_vector(int64_t size, size_t element_size);
void *jez_c_new_vector_start(JezNewVector *vector);

// The Handle of 'jez.native', which stands for something in C. 'end' gets the value once nothing in jez refers to the
// Handle any more, or after 'close()'. It can run on any thread. A function can also return NULL instead of a new one,
// and then 'isEmpty' is true. The value of an empty one is NULL.
typedef struct JezHandle JezHandle;
typedef struct JezNewHandle JezNewHandle;
JezNewHandle *jez_c_new_handle(void *value, void (*end)(void *value));
void *jez_c_handle_value(const JezHandle *handle);

// Ends the program with a message.
_Noreturn void jez_c_fail(const char *message);

#pragma GCC visibility pop

#endif
