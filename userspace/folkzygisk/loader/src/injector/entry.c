#include "daemon.h"
#include "logging.h"
#include "misc.h"

#include "hook.h"
#include "ptrace_clear.h"
#include "zn_api.h"

#define INJECT_FLAG_TANGO (1 << 0)
#define INJECT_FLAG_ZN    (1 << 1)

__attribute__((visibility("default")))
void entry(void *addr, size_t size, int inject_flags) {
  bool is_tango = (inject_flags & INJECT_FLAG_TANGO) != 0;
  bool is_zn = (inject_flags & INJECT_FLAG_ZN) != 0;

  LOGD("ReZygisk%s library injected, version %s", is_tango ? " [TANGO]" : "", ZKSU_VERSION);

  start_addr = addr;
  block_size = size;

  if (is_zn) {
    zn_entry();

    struct kernel_version version = parse_kversion();
    if (version.major > 3 || (version.major == 3 && version.minor >= 8)) {
      perform_ptrace_message_clear();
    }

    LOGD("ZN library execution done, addr: %p, size: %zu", addr, size);
    return;
  }

  LOGD("start plt hooking");
  hook_functions();

  struct kernel_version version = parse_kversion();
  if (version.major > 3 || (version.major == 3 && version.minor >= 8)) {
    LOGD("Supported kernel version %d.%d.%d, sending seccomp event", version.major, version.minor, version.patch);

    perform_ptrace_message_clear();
  }

  if (!rezygiskd_zygote_injected()) {
    LOGE("ReZygiskd is not running");

    return;
  }

  LOGD("Zygisk library execution done, addr: %p, size: %zu", addr, size);
}
