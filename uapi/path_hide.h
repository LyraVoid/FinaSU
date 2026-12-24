/* SPDX-License-Identifier: GPL-2.0-only WITH Linux-syscall-note */
#ifndef __KSU_UAPI_PATH_HIDE_H
#define __KSU_UAPI_PATH_HIDE_H

#include <linux/types.h>

#define KSU_PATH_HIDE_PATH_MAX 1024
#define KSU_PATH_HIDE_MAX_RULES 256

#define KSU_PATH_HIDE_OP_STATUS 0
#define KSU_PATH_HIDE_OP_SET_ENABLED 1
#define KSU_PATH_HIDE_OP_ADD 2
#define KSU_PATH_HIDE_OP_REMOVE 3
#define KSU_PATH_HIDE_OP_CLEAR 4
#define KSU_PATH_HIDE_OP_BEGIN 5
#define KSU_PATH_HIDE_OP_COMMIT 6
#define KSU_PATH_HIDE_OP_ABORT 7

struct ksu_path_hide_cmd {
    __u32 op;               /* Input: KSU_PATH_HIDE_OP_* */
    __u32 enabled;          /* Input/Output: feature enabled state */
    __u32 supported;        /* Output: kernel implements path hiding */
    __u32 compat_supported; /* Output: 32-bit syscall hooks available */
    __u32 rule_count;       /* Output: applied rule count */
    __u32 max_rules;        /* Output: KSU_PATH_HIDE_MAX_RULES */
    __u32 reserved;         /* Input/output: must be 0 */
    char path[KSU_PATH_HIDE_PATH_MAX]; /* Input: absolute path, NUL-terminated */
};

#endif
