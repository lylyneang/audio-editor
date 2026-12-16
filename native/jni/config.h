/*
 * Minimal hand-written config.h for building unmodified LAME 3.100
 * libmp3lame sources (encoder only) on Android (bionic, arm64) and on
 * the Linux host for verification. Equivalent to the subset of defines
 * ./configure would emit for these targets: no NASM, no SSE/vector
 * routines, no mpglib decoder (HAVE_MPGLIB undefined), no dmalloc.
 */
#ifndef LAME_CONFIG_H
#define LAME_CONFIG_H

#define STDC_HEADERS 1
#define HAVE_ERRNO_H 1
#define HAVE_FCNTL_H 1
#define HAVE_INTTYPES_H 1
#define HAVE_STDINT_H 1
#define HAVE_LIMITS_H 1
#define HAVE_STRING_H 1
#define HAVE_STRCHR 1
#define HAVE_MEMCPY 1

/* config.h.in provides these typedefs when the types are absent;
   neither bionic nor glibc provides ieee754_float*_t. */
typedef float ieee754_float32_t;
typedef double ieee754_float64_t;
typedef long double ieee854_float80_t;

#define PACKAGE "lame"
#define VERSION "3.100"

#endif /* LAME_CONFIG_H */
