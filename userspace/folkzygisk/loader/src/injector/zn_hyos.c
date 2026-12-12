#include <link.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/types.h>
#include <unistd.h>

#include "logging.h"
#include "plti.h"
#include "zn_api.h"
#include "zn_hyos.h"

#define MAX_HYOS_MODULES 32
#define MAX_HOOKED_LIBS 64

typedef int (*selinux_setcontext_fn)(uid_t uid, bool is_system_server,
                                     const char *seinfo, const char *pkgname);
typedef int (*pthread_setname_fn)(pthread_t thread, const char *name);

static bool g_hyos_active = false;
static bool g_hooks_installed = false;
static pid_t g_spawner_pid = -1;

static struct ZygiskNextHyosModule g_hyos_modules[MAX_HYOS_MODULES];
static size_t g_hyos_module_count = 0;

static struct plti g_hyos_plti;
static bool g_hyos_plti_ready = false;

static char *g_setcontext_libs[MAX_HOOKED_LIBS];
static size_t g_setcontext_lib_count = 0;
static char *g_setname_libs[MAX_HOOKED_LIBS];
static size_t g_setname_lib_count = 0;

static selinux_setcontext_fn g_orig_setcontext = NULL;
static pthread_setname_fn g_orig_setname = NULL;

static bool g_pending_specialize = false;
static char g_package_name[256];
static char g_se_info[256];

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

static void restore_child_hooks(void) {
  if (!g_hooks_installed || !g_hyos_plti_ready) return;
  g_hooks_installed = false;

  for (size_t i = 0; i < g_setcontext_lib_count; i++) {
    void *orig = NULL;
    plti_remove_hook(&g_hyos_plti, g_setcontext_libs[i], "selinux_android_setcontext", &orig);
    free(g_setcontext_libs[i]);
    g_setcontext_libs[i] = NULL;
  }
  g_setcontext_lib_count = 0;

  for (size_t i = 0; i < g_setname_lib_count; i++) {
    void *orig = NULL;
    plti_remove_hook(&g_hyos_plti, g_setname_libs[i], "pthread_setname_np", &orig);
    free(g_setname_libs[i]);
    g_setname_libs[i] = NULL;
  }
  g_setname_lib_count = 0;

  plti_deinit(&g_hyos_plti);
  g_hyos_plti_ready = false;
}

static int hook_selinux_android_setcontext(uid_t uid, bool is_system_server,
                                           const char *seinfo, const char *pkgname) {
  if (getpid() != g_spawner_pid) {
    g_se_info[0] = '\0';
    g_package_name[0] = '\0';

    if (seinfo) {
      snprintf(g_se_info, sizeof(g_se_info), "%s", seinfo);
    }
    if (pkgname) {
      snprintf(g_package_name, sizeof(g_package_name), "%s", pkgname);
    }
    g_pending_specialize = true;
    zn_prepare_child_companions();
  }

  if (g_orig_setcontext) {
    return g_orig_setcontext(uid, is_system_server, seinfo, pkgname);
  }
  return 0;
}

static int hook_pthread_setname_np(pthread_t thread, const char *name) {
  int rc = 0;
  if (g_orig_setname) {
    rc = g_orig_setname(thread, name);
  }

  if (getpid() != g_spawner_pid && g_pending_specialize && name && name[0] != '\0') {
    g_pending_specialize = false;
    restore_child_hooks();

    const char *pkg = g_package_name[0] != '\0' ? g_package_name : name;
    struct ZnHyosAppSpecializeArgs args = {
      .process_name = name,
      .package_name = pkg,
      .se_info = g_se_info,
    };

    LOGI("zn_hyos: specialize process=%s package=%s modules=%zu", name, pkg, g_hyos_module_count);
    for (size_t i = 0; i < g_hyos_module_count; i++) {
      if (g_hyos_modules[i].onAppSpecialized) {
        g_hyos_modules[i].onAppSpecialized(&args);
      }
    }
    zn_close_unused_child_companions();
  }

  return rc;
}

struct phdr_hook_ctx {
  bool setcontext_hooked;
  bool setname_hooked;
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
  if (plti_add_hook(&g_hyos_plti, name, "selinux_android_setcontext",
                    (void *)hook_selinux_android_setcontext, &orig)) {
    if (orig && !g_orig_setcontext) g_orig_setcontext = (selinux_setcontext_fn)orig;
    if (g_setcontext_lib_count < MAX_HOOKED_LIBS) {
      char *dup = strdup(name);
      if (dup) g_setcontext_libs[g_setcontext_lib_count++] = dup;
    }
    ctx->setcontext_hooked = true;
  }

  orig = NULL;
  if (plti_add_hook(&g_hyos_plti, name, "pthread_setname_np",
                    (void *)hook_pthread_setname_np, &orig)) {
    if (orig && !g_orig_setname) g_orig_setname = (pthread_setname_fn)orig;
    if (g_setname_lib_count < MAX_HOOKED_LIBS) {
      char *dup = strdup(name);
      if (dup) g_setname_libs[g_setname_lib_count++] = dup;
    }
    ctx->setname_hooked = true;
  }

  return 0;
}

void zn_hyos_init(void) {
  g_spawner_pid = getpid();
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

  if (!ctx.setcontext_hooked || !ctx.setname_hooked) {
    LOGW("hyos: incomplete hooks (setcontext=%d, setname=%d)",
         ctx.setcontext_hooked, ctx.setname_hooked);
  } else {
    LOGI("hyos: installed hooks for %zu module(s)", g_hyos_module_count);
  }
  g_hooks_installed = true;
}
