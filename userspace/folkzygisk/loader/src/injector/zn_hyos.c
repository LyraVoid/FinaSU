#include <errno.h>
#include <fcntl.h>
#include <link.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/syscall.h>
#include <sys/types.h>
#include <unistd.h>

#include "logging.h"
#include "plti.h"
#include "zn_hyos.h"

#define MAX_HYOS_MODULES 32
#define MAX_HOOK_SITES 64

typedef int (*selinux_setcontext_fn)(uid_t uid, bool is_system_server,
                                     const char *seinfo, const char *pkgname);

struct hook_site {
  char *lib_name;
  const char *symbol;
  void *original;
};

static bool g_hyos_active = false;
static bool g_hooks_installed = false;
static bool g_hyos_fired = false;
static pid_t g_spawner_pid = -1;

static struct ZygiskNextHyosModule g_hyos_modules[MAX_HYOS_MODULES];
static size_t g_hyos_module_count = 0;

static struct plti g_hyos_plti;
static bool g_hyos_plti_ready = false;

static struct hook_site g_hook_sites[MAX_HOOK_SITES];
static size_t g_hook_site_count = 0;

static selinux_setcontext_fn g_orig_setcontext = NULL;

static pid_t current_raw_pid(void) {
  return (pid_t)syscall(SYS_getpid);
}

bool zn_hyos_in_child(void) {
  return g_spawner_pid > 0 && current_raw_pid() != g_spawner_pid;
}

static int hyos_register_module(const void *module) {
  if (!g_hyos_active || !module) return ZN_FAILED;
  if (g_hyos_module_count >= MAX_HYOS_MODULES) return ZN_FAILED;

  const struct ZygiskNextHyosModule *mod = (const struct ZygiskNextHyosModule *)module;
  if (mod->target_api_version < 1 || mod->target_api_version > ZYGISK_NEXT_HYOS_API_VERSION) {
    return ZN_FAILED;
  }
  if (!mod->onAppSpecialized) return ZN_FAILED;

  g_hyos_modules[g_hyos_module_count++] = *mod;
  return ZN_SUCCESS;
}

static const struct ZygiskNextRuntime g_hyos_runtime = {
  .type = ZN_RUNTIME_HYOS,
  .api_version = ZYGISK_NEXT_HYOS_API_VERSION,
  .registerModule = hyos_register_module,
};

/*
 * Hooks are installed in the spawner. Every child inherits them, so each child
 * removes its own copies once it has been specialized, using the original
 * pointers saved at install time.
 */
static void restore_child_hooks(void) {
  if (!g_hooks_installed || !g_hyos_plti_ready) return;
  g_hooks_installed = false;

  for (size_t i = 0; i < g_hook_site_count; i++) {
    struct hook_site *site = &g_hook_sites[i];
    if (site->original) {
      plti_remove_hook(&g_hyos_plti, site->lib_name, site->symbol, &site->original);
    }
    free(site->lib_name);
    site->lib_name = NULL;
  }
  g_hook_site_count = 0;

  plti_deinit(&g_hyos_plti);
  g_hyos_plti_ready = false;
}

static bool install_site_hook(const char *lib, const char *symbol, void *handler, void **original) {
  if (g_hook_site_count >= MAX_HOOK_SITES) return false;

  char *dup = strdup(lib);
  if (!dup) return false;

  void *orig = NULL;
  if (!plti_add_hook(&g_hyos_plti, lib, symbol, handler, &orig)) {
    free(dup);
    return false;
  }

  struct hook_site *site = &g_hook_sites[g_hook_site_count++];
  site->lib_name = dup;
  site->symbol = symbol;
  site->original = orig;

  if (original) *original = orig;
  return true;
}

static bool is_spawner_cmdline(const char *name) {
  if (!name || name[0] == '\0') return true;
  if (strcmp(name, "usap64") == 0 || strcmp(name, "usap32") == 0 ||
      strcmp(name, "hyos_spawner") == 0) {
    return true;
  }
  size_t len = strlen(name);
  const char suffix[] = "/hyos_spawner";
  size_t slen = sizeof(suffix) - 1;
  return len >= slen && strcmp(name + len - slen, suffix) == 0;
}

/* Reads argv[0] from /proc/self/cmdline; the spawner rewrites it before setcontext. */
static bool read_process_name(char *buf, size_t size) {
  if (!buf || size == 0) return false;
  int fd;
  do {
    fd = open("/proc/self/cmdline", O_RDONLY | O_CLOEXEC);
  } while (fd < 0 && errno == EINTR);
  if (fd < 0) return false;

  ssize_t n;
  do {
    n = read(fd, buf, size - 1);
  } while (n < 0 && errno == EINTR);
  close(fd);
  if (n <= 0) return false;

  buf[n] = '\0';
  return !is_spawner_cmdline(buf);
}

static void dispatch_app_specialized(const char *seinfo, const char *pkgname) {
  if (g_hyos_fired || g_hyos_module_count == 0) return;
  g_hyos_fired = true;

  char process_buf[256] = { 0 };
  char package_buf[256] = { 0 };
  char se_info_buf[512] = { 0 };

  snprintf(package_buf, sizeof(package_buf), "%s", pkgname ? pkgname : "");
  snprintf(se_info_buf, sizeof(se_info_buf), "%s", seinfo ? seinfo : "");

  if (!read_process_name(process_buf, sizeof(process_buf))) {
    char comm[32] = { 0 };
    if (prctl(PR_GET_NAME, comm, 0, 0, 0) == 0 && !is_spawner_cmdline(comm)) {
      snprintf(process_buf, sizeof(process_buf), "%s", comm);
    } else if (package_buf[0] != '\0') {
      snprintf(process_buf, sizeof(process_buf), "%s", package_buf);
    } else {
      snprintf(process_buf, sizeof(process_buf), "hyos_app");
    }
  }

  if (package_buf[0] == '\0') {
    snprintf(package_buf, sizeof(package_buf), "%s", process_buf);
  }

  struct ZnHyosAppSpecializeArgs args = {
    .process_name = process_buf,
    .package_name = package_buf,
    .se_info = se_info_buf,
  };

  LOGI("zn_hyos: specialize process=%s package=%s modules=%zu",
       process_buf, package_buf, g_hyos_module_count);
  for (size_t i = 0; i < g_hyos_module_count; i++) {
    if (g_hyos_modules[i].onAppSpecialized) {
      g_hyos_modules[i].onAppSpecialized(&args);
    }
  }
}

/*
 * The original call applies uid, gid, groups and the app SELinux context. The
 * callback is dispatched only after that succeeds, matching the HyOS contract.
 */
static int hook_selinux_android_setcontext(uid_t uid, bool is_system_server,
                                           const char *seinfo, const char *pkgname) {
  int rc = g_orig_setcontext
      ? g_orig_setcontext(uid, is_system_server, seinfo, pkgname)
      : -1;

  if (!zn_hyos_in_child()) return rc;

  restore_child_hooks();

  if (rc == 0) {
    dispatch_app_specialized(seinfo, pkgname);
  } else {
    LOGW("zn_hyos: selinux_android_setcontext failed (%d)", rc);
  }
  return rc;
}

struct phdr_hook_ctx {
  bool setcontext_hooked;
};

static int phdr_install_cb(struct dl_phdr_info *info, size_t size, void *data) {
  (void)size;
  struct phdr_hook_ctx *ctx = (struct phdr_hook_ctx *)data;
  if (!info || !info->dlpi_name || info->dlpi_addr == 0) return 0;

  const char *name = info->dlpi_name;
  if (name[0] == '\0') {
    name = "/system_ext/bin/hyos_spawner";
  }

  if (strstr(name, "libzygisk.so") != NULL) return 0;

  uintptr_t ehdr_addr = (uintptr_t)info->dlpi_addr;
  for (ElfW(Half) i = 0; i < info->dlpi_phnum; i++) {
    if (info->dlpi_phdr[i].p_type == PT_LOAD && info->dlpi_phdr[i].p_offset == 0) {
      ehdr_addr += (uintptr_t)info->dlpi_phdr[i].p_vaddr;
      break;
    }
  }

  if (!plti_add_manual_lib(&g_hyos_plti, name, ehdr_addr)) {
    return 0;
  }

  void *orig = NULL;
  if (install_site_hook(name, "selinux_android_setcontext",
                        (void *)hook_selinux_android_setcontext, &orig)) {
    if (orig && !g_orig_setcontext) g_orig_setcontext = (selinux_setcontext_fn)orig;
    ctx->setcontext_hooked = true;
  }

  return 0;
}

void zn_hyos_init(void) {
  g_spawner_pid = current_raw_pid();
  g_hyos_active = true;
}

bool zn_hyos_is_active(void) {
  return g_hyos_active;
}

const struct ZygiskNextRuntime *zn_hyos_get_runtime(void) {
  if (!g_hyos_active) return NULL;
  return &g_hyos_runtime;
}

void zn_hyos_install_hooks(void) {
  if (!g_hyos_active || g_hyos_module_count == 0 || g_hooks_installed) return;

  if (!plti_init(&g_hyos_plti)) {
    LOGE("hyos: plti_init failed");
    return;
  }
  g_hyos_plti_ready = true;

  struct phdr_hook_ctx ctx = { 0 };
  dl_iterate_phdr(phdr_install_cb, &ctx);

  if (!ctx.setcontext_hooked) {
    LOGW("hyos: selinux_android_setcontext hook not installed");
  } else {
    LOGI("hyos: installed setcontext hook for %zu module(s)", g_hyos_module_count);
  }
  g_hooks_installed = true;
}
