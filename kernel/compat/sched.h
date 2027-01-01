#pragma once

#if defined(KSU_NO_SCHED_SIGNAL_HEADER) || defined(KSU_NO_SCHED_TASK_HEADER) ||                                        \
    defined(KSU_NO_SCHED_TASK_STACK_HEADER) || defined(KSU_NO_SCHED_USER_HEADER)
#include <linux/sched.h>
#endif
#ifndef KSU_NO_SCHED_SIGNAL_HEADER
#include <linux/sched/signal.h>
#endif
#ifndef KSU_NO_SCHED_TASK_HEADER
#include <linux/sched/task.h>
#endif
#ifndef KSU_NO_SCHED_TASK_STACK_HEADER
#include <linux/sched/task_stack.h>
#endif
#ifndef KSU_NO_SCHED_USER_HEADER
#include <linux/sched/user.h>
#endif
