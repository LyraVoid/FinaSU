#ifndef __KSU_FEATURE_PATH_HIDE_H
#define __KSU_FEATURE_PATH_HIDE_H

#include <linux/init.h>
#include <linux/types.h>
#include "uapi/path_hide.h"

int __init ksu_path_hide_init(void);
void __exit ksu_path_hide_exit(void);
int ksu_path_hide_handle(struct ksu_path_hide_cmd *cmd);

#endif
