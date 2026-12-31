#pragma once

#include <linux/poll.h>

#ifdef KSU_LEGACY_POLL
typedef unsigned int __poll_t;
#ifndef EPOLLIN
#define EPOLLIN POLLIN
#define EPOLLRDNORM POLLRDNORM
#define EPOLLHUP POLLHUP
#endif
#endif
