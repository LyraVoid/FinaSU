#pragma once

#include <linux/uaccess.h>

#ifdef KSU_LEGACY_USER_STRING
#define strncpy_from_user_nofault strncpy_from_unsafe_user
#endif
#ifdef KSU_LEGACY_USER_READ
#define copy_from_user_nofault probe_user_read
#endif
#ifdef KSU_LEGACY_USER_WRITE
#define copy_to_user_nofault probe_user_write
#endif
