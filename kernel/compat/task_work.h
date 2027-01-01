#pragma once

#include "compat/sched.h"
#include <linux/task_work.h>

#ifdef KSU_TASK_WORK_BOOL
#define TWA_RESUME true
#endif
