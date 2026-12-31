#pragma once

#include <linux/build_bug.h>

#ifndef static_assert
#define static_assert(expr, msg) _Static_assert(expr, msg)
#endif

#if !defined(__nocfi) && !defined(CONFIG_CFI_CLANG) && !defined(CONFIG_CFI) && !defined(CONFIG_KCFI)
#define __nocfi
#endif
