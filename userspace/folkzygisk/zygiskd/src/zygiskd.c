#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include <dirent.h>
#include <elf.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <sys/socket.h>
#include <sys/wait.h>

#include <linux/limits.h>
#include <unistd.h>

#include "constants.h"
#include "root_impl/common.h"
#include "root_impl/kernelsu.h"
#include "utils.h"
#include "folkzygisk_paths.h"

struct Module {
  char *name;
  int lib_fd;
  int companion;
};

struct ZnModule {
  char *mod_name;
  char *target;
  bool match_by_path;
  bool has_companion;
  char *lib_path;
  int lib_fd;
  int companion;
  int companion_owner;
};

struct Context {
  struct Module *modules;
  size_t len;
  struct ZnModule *zn_modules;
  size_t zn_len;
};

#define MAX_ZN_BROKERS 64

struct ZnBroker {
  int fd;
  size_t zn_index;
};

static int read_broker_fd(int fd) {
  char cmsgbuf[CMSG_SPACE(sizeof(int))];
  char buf[1];
  struct iovec iov = {
    .iov_base = buf,
    .iov_len = sizeof(buf)
  };
  struct msghdr msg = {
    .msg_iov = &iov,
    .msg_iovlen = 1,
    .msg_control = cmsgbuf,
    .msg_controllen = sizeof(cmsgbuf)
  };

  ssize_t ret = recvmsg(fd, &msg, MSG_DONTWAIT);
  if (ret <= 0) return -1;

  for (struct cmsghdr *cmsg = CMSG_FIRSTHDR(&msg); cmsg != NULL; cmsg = CMSG_NXTHDR(&msg, cmsg)) {
    if (cmsg->cmsg_level == SOL_SOCKET && cmsg->cmsg_type == SCM_RIGHTS &&
        cmsg->cmsg_len >= CMSG_LEN(sizeof(int))) {
      int recv_fd = -1;
      memcpy(&recv_fd, CMSG_DATA(cmsg), sizeof(int));
      return recv_fd;
    }
  }
  return -1;
}

struct rzd_msg_header {
  uint8_t cmd;
  uint32_t len;
  char data[0];
} __attribute__((packed));

struct rzd_info_payload {
  char impl[LONGEST_ROOT_IMPL_NAME];
  uint32_t modules_count;
  char data[0];
} __attribute__((packed));

#define PATH_MODULES_DIR "/data/adb/modules"
#define TMP_PATH FOLKZYGISK_RUNTIME_DIR
#define CONTROLLER_SOCKET TMP_PATH "/init_monitor"
#define PATH_CP_NAME TMP_PATH "/" LP_SELECT("cp32.sock", "cp64.sock")
#define ZYGISKD_FILE FOLKZYGISK_DAEMON_BASE LP_SELECT("32", "64")
#define ZYGISKD_PATH FOLKZYGISK_DAEMON_BASE LP_SELECT("32", "64")

#ifdef __aarch64__
  #define ARCH_STR "arm64-v8a"
#elif __arm__
  #define ARCH_STR "armeabi-v7a"
#elif __x86_64__
  #define ARCH_STR "x86_64"
#elif __i386__
  #define ARCH_STR "x86"
#else
  #error "Unsupported architecture"
  #define ARCH_STR "unknown"
#endif

/* WARNING: Dynamic memory based */
static void load_modules(struct Context *restrict context) {
  context->len = 0;
  context->modules = NULL;

  DIR *dir = opendir(PATH_MODULES_DIR);
  if (dir == NULL) {
    LOGE("Failed opening modules directory: %s.", PATH_MODULES_DIR);

    return;
  }

  LOGI("Loading modules for architecture: " ARCH_STR);

  struct dirent *entry;
  while ((entry = readdir(dir)) != NULL) {
    if (entry->d_type != DT_DIR) continue; /* INFO: Only directories */
    if (strcmp(entry->d_name, ".") == 0 || strcmp(entry->d_name, "..") == 0 || strcmp(entry->d_name, "rezygisk") == 0) continue;

    char *name = entry->d_name;
    char so_path[PATH_MAX];
    snprintf(so_path, PATH_MAX, "/data/adb/modules/%s/zygisk/" ARCH_STR ".so", name);

    if (access(so_path, R_OK) == -1) continue;

    char disabled[PATH_MAX];
    snprintf(disabled, PATH_MAX, "/data/adb/modules/%s/disable", name);

    if (access(disabled, F_OK) == 0) continue;

    int lib_fd = open(so_path, O_RDONLY | O_CLOEXEC);
    if (lib_fd == -1) {
      LOGE("Failed loading module \"%s\"", name);

      continue;
    }

    struct Module *tmp_modules = realloc(context->modules, (context->len + 1) * sizeof(struct Module));
    if (tmp_modules == NULL) {
      LOGE("Failed reallocating memory for modules.");

      close(lib_fd);

      for (size_t i = 0; i < context->len; i++) {
        free(context->modules[i].name);
        if (context->modules[i].companion >= 0) close(context->modules[i].companion);
        if (context->modules[i].lib_fd >= 0) close(context->modules[i].lib_fd);
      }

      free(context->modules);
      context->modules = NULL;
      context->len = 0;

      closedir(dir);

      return;
    }
    context->modules = tmp_modules;

    context->modules[context->len].name = strdup(name);
    if (context->modules[context->len].name == NULL) {
      LOGE("Failed to strdup for the module \"%s\": %s", name, strerror(errno));

      close(lib_fd);

      for (size_t i = 0; i < context->len; i++) {
        free(context->modules[i].name);
        if (context->modules[i].companion >= 0) close(context->modules[i].companion);
        if (context->modules[i].lib_fd >= 0) close(context->modules[i].lib_fd);
      }

      free(context->modules);
      context->modules = NULL;
      context->len = 0;

      closedir(dir);

      return;
    }

    context->modules[context->len].lib_fd = lib_fd;
    context->modules[context->len].companion = -1;
    context->len++;
  }

  closedir(dir);
}

static bool elf_matches_arch(const char *path) {
  int fd = open(path, O_RDONLY | O_CLOEXEC);
  if (fd < 0) return false;

  unsigned char ident[EI_NIDENT];
  ssize_t n = read(fd, ident, sizeof(ident));
  close(fd);

  if (n != (ssize_t)sizeof(ident)) return false;
  if (memcmp(ident, ELFMAG, SELFMAG) != 0) return false;

#ifdef __LP64__
  return ident[EI_CLASS] == ELFCLASS64;
#else
  return ident[EI_CLASS] == ELFCLASS32;
#endif
}

static void expand_module_id(const char *src, const char *mod_name, char *dst, size_t dst_size) {
  size_t out = 0;
  size_t mod_len = strlen(mod_name);
  for (size_t i = 0; src[i] != '\0' && out + 1 < dst_size; ) {
    if (strncmp(src + i, "${moduleId}", 11) == 0) {
      size_t copy = mod_len < (dst_size - 1 - out) ? mod_len : (dst_size - 1 - out);
      memcpy(dst + out, mod_name, copy);
      out += copy;
      i += 11;
    } else if (strncmp(src + i, "$moduleId", 9) == 0 &&
               (src[i + 9] == '\0' || src[i + 9] == '/')) {
      size_t copy = mod_len < (dst_size - 1 - out) ? mod_len : (dst_size - 1 - out);
      memcpy(dst + out, mod_name, copy);
      out += copy;
      i += 9;
    } else {
      dst[out++] = src[i++];
    }
  }
  dst[out] = '\0';
}

static void parse_zn_manifest(struct Context *restrict context, const char *mod_name, const char *mod_dir) {
  char manifest_path[PATH_MAX];
  snprintf(manifest_path, sizeof(manifest_path), "%s/zn_modules.txt", mod_dir);

  FILE *fp = fopen(manifest_path, "r");
  if (!fp) return;

  char resolved_mod_dir[PATH_MAX];
  if (!realpath(mod_dir, resolved_mod_dir)) {
    fclose(fp);
    return;
  }
  size_t mod_dir_len = strlen(resolved_mod_dir);

  char line[PATH_MAX * 2];
  while (fgets(line, sizeof(line), fp) != NULL) {
    char *p = line;
    while (*p == ' ' || *p == '\t') p++;
    if (*p == '\0' || *p == '\n' || *p == '\r' || *p == '#') continue;

    bool match_by_path = false;
    if (strncmp(p, "path=", 5) == 0) {
      match_by_path = true;
      p += 5;
    } else if (strncmp(p, "name=", 5) == 0) {
      match_by_path = false;
      p += 5;
    } else {
      continue;
    }

    char *target = p;
    while (*p && *p != ' ' && *p != '\t' && *p != '\r' && *p != '\n') p++;
    if (*p == '\0' || *p == '\r' || *p == '\n') continue;
    *p++ = '\0';

    bool has_companion = false;
    char *lib = NULL;
    while (*p && *p != '\r' && *p != '\n') {
      while (*p == ' ' || *p == '\t') p++;
      if (*p == '\0' || *p == '\r' || *p == '\n' || *p == '#') break;

      char *tok = p;
      while (*p && *p != ' ' && *p != '\t' && *p != '\r' && *p != '\n') p++;
      if (*p != '\0') *p++ = '\0';

      if (strcmp(tok, "companion") == 0) {
        has_companion = true;
      } else if (!lib) {
        lib = tok;
      }
    }

    if (target[0] == '\0' || !lib || lib[0] == '\0') continue;

    char expanded_lib[PATH_MAX];
    expand_module_id(lib, mod_name, expanded_lib, sizeof(expanded_lib));

    char candidate[PATH_MAX];
    if (expanded_lib[0] == '/') {
      snprintf(candidate, sizeof(candidate), "%s", expanded_lib);
    } else {
      snprintf(candidate, sizeof(candidate), "%s/%s", mod_dir, expanded_lib);
    }

    char resolved_lib[PATH_MAX];
    if (!realpath(candidate, resolved_lib)) {
      LOGW("Skipping unresolved zn library: %s", candidate);
      continue;
    }

    if (strncmp(resolved_lib, resolved_mod_dir, mod_dir_len) != 0 ||
        resolved_lib[mod_dir_len] != '/') {
      LOGW("Skipping zn library outside module dir: %s", resolved_lib);
      continue;
    }

    if (!elf_matches_arch(resolved_lib)) continue;

    int lib_fd = open(resolved_lib, O_RDONLY | O_CLOEXEC);
    if (lib_fd < 0) continue;

    int companion_owner = -1;
    for (size_t j = 0; j < context->zn_len; j++) {
      if (strcmp(context->zn_modules[j].lib_path, resolved_lib) == 0) {
        companion_owner = (context->zn_modules[j].companion_owner >= 0)
            ? context->zn_modules[j].companion_owner
            : (int)j;
        if (has_companion) {
          context->zn_modules[companion_owner].has_companion = true;
        }
        break;
      }
    }

    struct ZnModule *grown = realloc(context->zn_modules, (context->zn_len + 1) * sizeof(struct ZnModule));
    if (!grown) {
      close(lib_fd);
      break;
    }
    context->zn_modules = grown;

    struct ZnModule *entry = &context->zn_modules[context->zn_len];
    entry->mod_name = strdup(mod_name);
    entry->target = strdup(target);
    entry->match_by_path = match_by_path;
    entry->has_companion = has_companion;
    entry->lib_path = strdup(resolved_lib);
    entry->lib_fd = lib_fd;
    entry->companion = -1;
    entry->companion_owner = companion_owner;

    if (!entry->mod_name || !entry->target || !entry->lib_path) {
      free(entry->mod_name);
      free(entry->target);
      free(entry->lib_path);
      close(lib_fd);
      continue;
    }

    context->zn_len++;
    LOGI("Registered zn module \"%s\" (%s=%s%s -> %s)", mod_name,
         match_by_path ? "path" : "name", target,
         has_companion ? " companion" : "", resolved_lib);
  }

  fclose(fp);
}

static void load_zn_modules(struct Context *restrict context) {
  context->zn_modules = NULL;
  context->zn_len = 0;

  DIR *dir = opendir(PATH_MODULES_DIR);
  if (!dir) return;

  struct dirent *entry;
  while ((entry = readdir(dir)) != NULL) {
    if (entry->d_type != DT_DIR) continue;
    if (strcmp(entry->d_name, ".") == 0 || strcmp(entry->d_name, "..") == 0) continue;

    char mod_dir[PATH_MAX];
    snprintf(mod_dir, sizeof(mod_dir), "%s/%s", PATH_MODULES_DIR, entry->d_name);

    char marker[PATH_MAX];
    snprintf(marker, sizeof(marker), "%s/disable", mod_dir);
    if (access(marker, F_OK) == 0) continue;

    snprintf(marker, sizeof(marker), "%s/remove", mod_dir);
    if (access(marker, F_OK) == 0) continue;

    parse_zn_manifest(context, entry->d_name, mod_dir);
  }

  closedir(dir);
}

static void free_modules(struct Context *restrict context) {
  for (size_t i = 0; i < context->len; i++) {
    free(context->modules[i].name);
    if (context->modules[i].companion >= 0) close(context->modules[i].companion);
    if (context->modules[i].lib_fd >= 0) close(context->modules[i].lib_fd);
  }

  free(context->modules);
  context->modules = NULL;
  context->len = 0;

  for (size_t i = 0; i < context->zn_len; i++) {
    free(context->zn_modules[i].mod_name);
    free(context->zn_modules[i].target);
    free(context->zn_modules[i].lib_path);
    if (context->zn_modules[i].companion_owner < 0 && context->zn_modules[i].companion >= 0) {
      close(context->zn_modules[i].companion);
    }
    if (context->zn_modules[i].lib_fd >= 0) close(context->zn_modules[i].lib_fd);
  }

  free(context->zn_modules);
  context->zn_modules = NULL;
  context->zn_len = 0;
}

static int create_daemon_socket(void) {
  set_socket_create_context("u:r:zygote:s0");

  return unix_listener_from_path(PATH_CP_NAME);
}

static int spawn_companion(char *restrict argv[], char *restrict name, int lib_fd, bool is_zn) {
  int sockets[2];
  if (socketpair(AF_UNIX, SOCK_STREAM, 0, sockets) == -1) {
    LOGE("Failed creating socket pair.");

    return -1;
  }

  int daemon_fd = sockets[0];
  int companion_fd = sockets[1];

  pid_t pid = fork();
  if (pid < 0) {
    LOGE("Failed forking companion: %s", strerror(errno));

    close(companion_fd);
    close(daemon_fd);

    return -1;
  }

  if (pid > 0) {
    close(companion_fd);

    int status = 0;
    waitpid(pid, &status, 0);

    if (!WIFEXITED(status) || WEXITSTATUS(status) != 0) {
      LOGE("Exited with status %d", status);

      close(daemon_fd);

      return -1;
    }

    if (write_string(daemon_fd, name) == -1) {
      LOGE("Failed writing module name.");

      close(daemon_fd);

      return -1;
    }

    if (write_fd(daemon_fd, lib_fd) == -1) {
      LOGE("Failed sending library fd.");

      close(daemon_fd);

      return -1;
    }

    if (write_uint8_t(daemon_fd, is_zn ? 1 : 0) != sizeof(uint8_t)) {
      LOGE("Failed sending companion kind.");

      close(daemon_fd);

      return -1;
    }

    uint8_t response = 0;
    ssize_t ret = read_uint8_t(daemon_fd, &response);
    if (ret <= 0) {
      LOGE("Failed reading companion response.");

      close(daemon_fd);

      return -1;
    }

    switch (response) {
      /* INFO: Even without any entry, we should still just deal with it */
      case 0: {
        close(daemon_fd);

        return -2;
      }
      case 1: { return daemon_fd; }
      /* TODO: Should we be closing daemon socket here? (in non-0-and-1 case) */
      default: {
        close(daemon_fd);

        return -1;
      }
    }
  /* INFO: if pid == 0: */
  }

  close(daemon_fd);

  /* INFO: There is no case where this will fail with a valid fd. */
  /* INFO: Remove FD_CLOEXEC flag to avoid closing upon exec */
  if (fcntl(companion_fd, F_SETFD, 0) == -1) {
    LOGE("Failed removing FD_CLOEXEC flag: %s", strerror(errno));

    close(companion_fd);

    exit(1);
  }

  char *process = argv[0];
  char nice_name[256];
  char *last = strrchr(process, '/');
  if (last == NULL) {
    snprintf(nice_name, sizeof(nice_name), "%s", process);
  } else {
    snprintf(nice_name, sizeof(nice_name), "%s", last + 1);
  }

  char process_name[256];
  snprintf(process_name, sizeof(process_name), "%s-%s", nice_name, name);

  char companion_fd_str[32];
  snprintf(companion_fd_str, sizeof(companion_fd_str), "%d", companion_fd);

  char companion[] = "companion";
  char *eargv[] = { process_name, companion, companion_fd_str, NULL };
  if (non_blocking_execv(ZYGISKD_PATH, eargv) == -1) {
    LOGE("Failed executing companion: %s", strerror(errno));

    close(companion_fd);

    exit(1);
  }

  exit(0);
}

/* WARNING: Dynamic memory based */
void zygiskd_start(char *restrict argv[]) {
  /* INFO: When implementation is None or Multiple, it won't set the values
            for the context, causing it to have garbage values. In response
            to that, "= { 0 }" is used to ensure that the values are clean. */
  struct Context context = { 0 };

  struct root_impl impl;
  get_impl(&impl);
  if (impl.impl == None || impl.impl == Multiple) {
    const char *msg = NULL;
    if (impl.impl == None) msg = "Unsupported environment: Unknown root implementation";
    else msg = "Unsupported environment: Multiple root implementations found";

    LOGE("%s", msg);

    size_t err_len = strlen(msg) + 1;

    struct rzd_msg_header *message = malloc(sizeof(struct rzd_msg_header) + err_len);
    if (message == NULL) {
      LOGE("Failed allocating error info message: %s", strerror(errno));

      exit(EXIT_FAILURE);
    }

    message->cmd = DAEMON_SET_ERROR_INFO;
    message->len = (uint32_t)err_len;
    memcpy(message->data, msg, err_len);

    unix_datagram_sendto(CONTROLLER_SOCKET, message, sizeof(struct rzd_msg_header) + err_len);
    free(message);

    exit(EXIT_FAILURE);
  } else {
    load_modules(&context);
    load_zn_modules(&context);

    size_t info_len = sizeof(struct rzd_info_payload);
    for (size_t i = 0; i < context.len; i++) {
      info_len += strlen(context.modules[i].name) + 1;
    }

    struct rzd_msg_header *message = malloc(sizeof(struct rzd_msg_header) + info_len);
    if (message == NULL) {
      LOGE("Failed allocating info message: %s", strerror(errno));

      free_modules(&context);
      root_impl_cleanup();

      return;
    }

    message->cmd = DAEMON_SET_INFO;
    message->len = (uint32_t)info_len;

    struct rzd_info_payload *info = (void *)message->data;
    stringify_root_impl_name(impl, info->impl);
    info->modules_count = (uint32_t)context.len;

    char *raw_payload = info->data;
    for (size_t i = 0; i < context.len; i++) {
      size_t module_name_len = strlen(context.modules[i].name);
      memcpy(raw_payload, context.modules[i].name, module_name_len + 1);
      raw_payload += module_name_len + 1;
    }

    unix_datagram_sendto(CONTROLLER_SOCKET, message, sizeof(struct rzd_msg_header) + info_len);
    free(message);

    LOGI("Sent root implementation and modules information to controller socket");
  }

  int socket_fd = create_daemon_socket();
  if (socket_fd == -1) {
    LOGE("Failed creating daemon socket");

    free_modules(&context);

    root_impl_cleanup();

    return;
  }

  struct sigaction sa = { .sa_handler = SIG_IGN };
  sigaction(SIGPIPE, &sa, NULL);

  struct ZnBroker brokers[MAX_ZN_BROKERS];
  size_t broker_count = 0;

  bool first_process = true;
  while (1) {
    struct pollfd pfds[1 + MAX_ZN_BROKERS];
    pfds[0].fd = socket_fd;
    pfds[0].events = POLLIN;
    pfds[0].revents = 0;
    for (size_t b = 0; b < broker_count; b++) {
      pfds[1 + b].fd = brokers[b].fd;
      pfds[1 + b].events = POLLIN;
      pfds[1 + b].revents = 0;
    }

    int ready = poll(pfds, (nfds_t)(1 + broker_count), -1);
    if (ready < 0) {
      if (errno == EINTR) continue;
      LOGE("poll: %s", strerror(errno));
      break;
    }

    for (size_t b = 0; b < broker_count; ) {
      short ev = pfds[1 + b].revents;
      if (ev & POLLIN) {
        int child_fd = read_broker_fd(brokers[b].fd);
        if (child_fd >= 0) {
          size_t idx = brokers[b].zn_index;
          if (idx < context.zn_len) {
            struct ZnModule *zm = &context.zn_modules[idx];
            struct ZnModule *owner = (zm->companion_owner >= 0)
                ? &context.zn_modules[zm->companion_owner]
                : zm;
            if (owner->companion >= 0 && !check_unix_socket(owner->companion, false)) {
              LOGE(" - ZN companion for \"%s\" crashed", owner->mod_name);
              close(owner->companion);
              owner->companion = -1;
            }
            if (owner->companion < 0) {
              owner->companion = spawn_companion(argv, owner->mod_name, owner->lib_fd, true);
              if (owner->companion >= 0) {
                LOGI(" - Spawned zn companion for \"%s\": %d", owner->mod_name, owner->companion);
              } else {
                LOGE(" - Failed to spawn zn companion for \"%s\"", owner->mod_name);
              }
            }
            if (owner->companion >= 0) {
              if (write_fd(owner->companion, child_fd) == -1) {
                LOGE(" - Failed forwarding brokered zn companion fd for \"%s\"", owner->mod_name);
                write_uint8_t(child_fd, 0);
                close(owner->companion);
                owner->companion = -1;
              }
            } else {
              write_uint8_t(child_fd, 0);
            }
          } else {
            write_uint8_t(child_fd, 0);
          }
          close(child_fd);
        }
      }
      if (ev & (POLLHUP | POLLERR | POLLNVAL)) {
        close(brokers[b].fd);
        brokers[b] = brokers[broker_count - 1];
        pfds[1 + b] = pfds[broker_count];
        broker_count--;
        continue;
      }
      b++;
    }

    if (!(pfds[0].revents & POLLIN)) {
      if (pfds[0].revents & (POLLERR | POLLNVAL)) break;
      continue;
    }

    int client_fd = accept(socket_fd, NULL, NULL);
    if (client_fd == -1) {
      if (errno == EINTR || errno == EAGAIN) continue;
      LOGE("accept: %s", strerror(errno));

      break;
    }

    uint8_t action8 = 0;
    ssize_t len = read_uint8_t(client_fd, &action8);
    if (len == -1) {
      LOGE("read: %s", strerror(errno));

      close(client_fd);

      continue;
    } else if (len == 0) {
      LOGI("Client disconnected");

      close(client_fd);

      continue;
    }

    enum DaemonSocketAction action = (enum DaemonSocketAction)action8;

    switch (action) {
      case ZygoteInjected: {
        /* FinaSU: associate acknowledgements with the actual socket peer. */
        struct ucred peer;
        socklen_t peer_size = sizeof(peer);
        if (getsockopt(client_fd, SOL_SOCKET, SO_PEERCRED, &peer, &peer_size) != 0
            || peer_size != sizeof(peer) || peer.pid <= 0) {
          LOGE("Cannot identify injected zygote peer");
          break;
        }
        struct {
          struct rzd_msg_header header;
          int32_t pid;
        } __attribute__((packed)) message = {
          .header = { .cmd = ZYGOTE_INJECTED, .len = sizeof(int32_t) },
          .pid = peer.pid
        };
        unix_datagram_sendto(CONTROLLER_SOCKET, &message, sizeof(message));

        break;
      }
      case ZygoteRestart: {
        for (size_t i = 0; i < context.len; i++) {
          if (context.modules[i].companion <= -1) continue;

          close(context.modules[i].companion);
          context.modules[i].companion = -1;
        }

        break;
      }
      case GetProcessFlags: {
        uint32_t uid = 0;
        ssize_t ret = read_uint32_t(client_fd, &uid);
        ASSURE_SIZE_READ("GetProcessFlags", "uid", ret, sizeof(uid), break);

        /* INFO: Only used for Magisk, as it saves process names and not UIDs. */
        char process[PROCESS_NAME_MAX_LEN];
        ret = read_string(client_fd, process, sizeof(process));
        if (ret == -1) {
          LOGE("Failed reading process name.");

          break;
        }

        uint32_t flags = 0;
        if (first_process) {
          flags |= PROCESS_IS_FIRST_STARTED;

          first_process = false;
        }

        if (uid_is_manager(uid)) {
          flags |= PROCESS_IS_MANAGER;
        } else {
          if (uid_granted_root(uid)) {
            flags |= PROCESS_GRANTED_ROOT;
          }
          if (uid_should_umount(uid, (const char *const)process)) {
            flags |= PROCESS_ON_DENYLIST;
          }
        }

        switch (impl.impl) {
          case None: { break; }
          case Multiple: { break; }
          case KernelSU: {
            flags |= PROCESS_ROOT_IS_KSU;
            if (ksu_kernel_owns_umount()) flags |= PROCESS_KERNEL_OWNS_UMOUNT;

            break;
          }
          case APatch: {
            flags |= PROCESS_ROOT_IS_APATCH;

            break;
          }
          case Magisk: {
            flags |= PROCESS_ROOT_IS_MAGISK;

            break;
          }
        }

        ret = write_uint32_t(client_fd, flags);
        ASSURE_SIZE_WRITE("GetProcessFlags", "flags", ret, sizeof(flags), break);

        break;
      }
      case GetInfo: {
        uint32_t flags = 0;

        switch (impl.impl) {
          case None: { break; }
          case Multiple: { break; }
          case KernelSU: {
            flags |= PROCESS_ROOT_IS_KSU;

            break;
          }
          case APatch: {
            flags |= PROCESS_ROOT_IS_APATCH;

            break;
          }
          case Magisk: {
            flags |= PROCESS_ROOT_IS_MAGISK;

            break;
          }
        }

        ssize_t ret = write_uint32_t(client_fd, flags);
        ASSURE_SIZE_WRITE("GetInfo", "flags", ret, sizeof(flags), break);

        /* TODO: Use pid_t */
        uint32_t pid = (uint32_t)getpid();
        ret = write_uint32_t(client_fd, pid);
        ASSURE_SIZE_WRITE("GetInfo", "pid", ret, sizeof(pid), break);

        size_t modules_len = context.len;
        ret = write_size_t(client_fd, modules_len);
        ASSURE_SIZE_WRITE("GetInfo", "modules_len", ret, sizeof(modules_len), break);

        for (size_t i = 0; i < modules_len; i++) {
          ret = write_string(client_fd, context.modules[i].name);
          if (ret == -1) {
            LOGE("Failed writing module name.");

            break;
          }
        }

        break;
      }
      case ReadModules: {
        size_t clen = context.len;
        ssize_t ret = write_size_t(client_fd, clen);
        ASSURE_SIZE_WRITE("ReadModules", "len", ret, sizeof(clen), break);

        for (size_t i = 0; i < clen; i++) {
          char lib_path[PATH_MAX];
          snprintf(lib_path, PATH_MAX, "/data/adb/modules/%s/zygisk/" ARCH_STR ".so", context.modules[i].name);

          if (write_string(client_fd, lib_path) == -1) {
            LOGE("Failed writing module path.");

            break;
          }
        }

        break;
      }
      case RequestCompanionSocket: {
        size_t index = 0;
        ssize_t ret = read_size_t(client_fd, &index);
        ASSURE_SIZE_READ("RequestCompanionSocket", "index", ret, sizeof(index), break);

        if (index >= context.len) {
          LOGE("Invalid module index: %zu", index);

          ret = write_uint8_t(client_fd, 0);
          ASSURE_SIZE_WRITE("RequestCompanionSocket", "response", ret, sizeof(uint8_t), break);

          break;
        }

        struct Module *module = &context.modules[index];
        if (module->companion >= 0) {
          if (!check_unix_socket(module->companion, false)) {
            LOGE(" - Companion for module \"%s\" crashed", module->name);

            close(module->companion);
            module->companion = -1;
          }
        }

        if (module->companion <= -1) {
          module->companion = spawn_companion(argv, module->name, module->lib_fd, false);

          if (module->companion >= 0) {
            LOGI(" - Spawned companion for \"%s\": %d", module->name, module->companion);
          } else if (module->companion == -2) {
            LOGE(" - No companion spawned for \"%s\" because it has no entry.", module->name);
          } else {
            LOGE(" - Failed to spawn companion for \"%s\": %s", module->name, strerror(errno));
          }
        }

        /*
          INFO: Companion already exists or was created. In any way,
                 it should be in the while loop to receive fds now,
                 so just sending the file descriptor of the client is
                 safe.
        */
        if (module->companion >= 0) {
          LOGI(" - Sending companion fd socket of module \"%s\"", module->name);

          if (write_fd(module->companion, client_fd) == -1) {
            LOGE(" - Failed to send companion fd socket of module \"%s\"", module->name);

            ret = write_uint8_t(client_fd, 0);
            ASSURE_SIZE_WRITE("RequestCompanionSocket", "response", ret, sizeof(uint8_t), break);

            close(module->companion);
            module->companion = -1;
          }
        } else {
          LOGE(" - Failed to spawn companion for module \"%s\"", module->name);

          ret = write_uint8_t(client_fd, 0);
          ASSURE_SIZE_WRITE("RequestCompanionSocket", "response", ret, sizeof(uint8_t), break);
        }

        break;
      }
      case GetModuleDir: {
        size_t index = 0;
        ssize_t ret = read_size_t(client_fd, &index);
        ASSURE_SIZE_READ("GetModuleDir", "index", ret, sizeof(index), break);

        if (index >= context.len) {
          LOGE("Invalid module index: %zu", index);

          ret = write_uint8_t(client_fd, 0);
          ASSURE_SIZE_WRITE("GetModuleDir", "response", ret, sizeof(uint8_t), break);

          break;
        }

        char module_dir[PATH_MAX];
        snprintf(module_dir, PATH_MAX, "%s/%s", PATH_MODULES_DIR, context.modules[index].name);

        int fd = open(module_dir, O_RDONLY);
        if (fd == -1) {
          LOGE("Failed opening module directory \"%s\": %s", module_dir, strerror(errno));

          break;
        }

        if (write_fd(client_fd, fd) == -1) {
          LOGE("Failed sending module directory \"%s\" fd: %s", module_dir, strerror(errno));

          close(fd);

          break;
        }

        close(fd);

        break;
      }
      case UpdateMountNamespace: {
        pid_t pid = 0;
        ssize_t ret = read_uint32_t(client_fd, (uint32_t *)&pid);
        ASSURE_SIZE_READ("UpdateMountNamespace", "pid", ret, sizeof(pid), break);

        uint8_t mns_state = 0;
        ret = read_uint8_t(client_fd, &mns_state);
        ASSURE_SIZE_READ("UpdateMountNamespace", "mns_state", ret, sizeof(mns_state), break);

        uint32_t our_pid = (uint32_t)getpid();
        ret = write_uint32_t(client_fd, our_pid);
        ASSURE_SIZE_WRITE("UpdateMountNamespace", "our_pid", ret, sizeof(our_pid), break);

        if ((enum MountNamespaceState)mns_state == Clean)
          save_mns_fd(pid, Mounted, impl);

        int ns_fd = save_mns_fd(pid, (enum MountNamespaceState)mns_state, impl);
        if (ns_fd == -1) {
          LOGE("Failed to save mount namespace fd for pid %d: %s", pid, strerror(errno));

          ret = write_uint32_t(client_fd, (uint32_t)0);
          ASSURE_SIZE_WRITE("UpdateMountNamespace", "ns_fd", ret, sizeof(ns_fd), break);

          break;
        }

        ret = write_uint32_t(client_fd, (uint32_t)ns_fd);
        ASSURE_SIZE_WRITE("UpdateMountNamespace", "ns_fd", ret, sizeof(ns_fd), break);

        break;
      }
      case RemoveModule: {
        size_t index = 0;
        ssize_t ret = read_size_t(client_fd, &index);
        ASSURE_SIZE_READ("RemoveModule", "index", ret, sizeof(index), break);

        if (index >= context.len) {
          LOGE("Invalid module index: %zu", index);

          ret = write_uint8_t(client_fd, 0);
          ASSURE_SIZE_WRITE("RemoveModule", "response", ret, sizeof(uint8_t), break);

          break;
        }

        struct Module *module = &context.modules[index];
        if (module->companion >= 0) {
          close(module->companion);
          module->companion = -1;
        }

        free(module->name);
        module->name = NULL;

        if (module->lib_fd >= 0) {
          close(module->lib_fd);
          module->lib_fd = -1;
        }

        memmove(&context.modules[index], &context.modules[index + 1], (context.len - index - 1) * sizeof(struct Module));
        context.len--;

        ret = write_uint8_t(client_fd, 1);
        ASSURE_SIZE_WRITE("RemoveModule", "response", ret, sizeof(uint8_t), break);

        break;
      }
      case ReadZnModules: {
        char program[PATH_MAX];
        ssize_t ret = read_string(client_fd, program, sizeof(program));
        if (ret == -1) {
          LOGE("Failed reading program path for ReadZnModules.");
          break;
        }

        const char *base = strrchr(program, '/');
        base = base ? base + 1 : program;

        size_t match_count = 0;
        for (size_t i = 0; i < context.zn_len; i++) {
          struct ZnModule *zm = &context.zn_modules[i];
          bool matched = zm->match_by_path
              ? (strcmp(program, zm->target) == 0)
              : (strcmp(base, zm->target) == 0);
          if (matched) match_count++;
        }

        ret = write_size_t(client_fd, match_count);
        ASSURE_SIZE_WRITE("ReadZnModules", "count", ret, sizeof(match_count), break);

        for (size_t i = 0; i < context.zn_len; i++) {
          struct ZnModule *zm = &context.zn_modules[i];
          bool matched = zm->match_by_path
              ? (strcmp(program, zm->target) == 0)
              : (strcmp(base, zm->target) == 0);
          if (!matched) continue;

          ret = write_size_t(client_fd, i);
          ASSURE_SIZE_WRITE("ReadZnModules", "index", ret, sizeof(i), break);

          if (write_string(client_fd, zm->lib_path) == -1) {
            LOGE("Failed writing zn module path.");
            break;
          }
        }

        break;
      }
      case RequestZnCompanionSocket: {
        size_t index = 0;
        ssize_t ret = read_size_t(client_fd, &index);
        ASSURE_SIZE_READ("RequestZnCompanionSocket", "index", ret, sizeof(index), break);

        if (index >= context.zn_len) {
          LOGE("Invalid zn module index: %zu", index);
          ret = write_uint8_t(client_fd, 0);
          ASSURE_SIZE_WRITE("RequestZnCompanionSocket", "response", ret, sizeof(uint8_t), break);
          break;
        }

        struct ZnModule *zm = &context.zn_modules[index];
        struct ZnModule *owner = (zm->companion_owner >= 0)
            ? &context.zn_modules[zm->companion_owner]
            : zm;
        if (owner->companion >= 0 && !check_unix_socket(owner->companion, false)) {
          LOGE(" - ZN companion for \"%s\" crashed", owner->mod_name);
          close(owner->companion);
          owner->companion = -1;
        }

        if (owner->companion < 0) {
          owner->companion = spawn_companion(argv, owner->mod_name, owner->lib_fd, true);
          if (owner->companion >= 0) {
            LOGI(" - Spawned zn companion for \"%s\": %d", owner->mod_name, owner->companion);
          } else {
            LOGE(" - Failed to spawn zn companion for \"%s\"", owner->mod_name);
          }
        }

        if (owner->companion >= 0) {
          if (write_fd(owner->companion, client_fd) == -1) {
            LOGE(" - Failed sending zn companion fd for \"%s\"", owner->mod_name);
            ret = write_uint8_t(client_fd, 0);
            ASSURE_SIZE_WRITE("RequestZnCompanionSocket", "response", ret, sizeof(uint8_t), break);
            close(owner->companion);
            owner->companion = -1;
          }
        } else {
          ret = write_uint8_t(client_fd, 0);
          ASSURE_SIZE_WRITE("RequestZnCompanionSocket", "response", ret, sizeof(uint8_t), break);
        }

        break;
      }
      case RegisterZnCompanionBroker: {
        size_t index = 0;
        ssize_t ret = read_size_t(client_fd, &index);
        ASSURE_SIZE_READ("RegisterZnCompanionBroker", "index", ret, sizeof(index), break);

        int broker_fd = read_fd(client_fd);
        if (broker_fd < 0 || index >= context.zn_len || broker_count >= MAX_ZN_BROKERS) {
          if (broker_fd >= 0) close(broker_fd);
          ret = write_uint8_t(client_fd, 0);
          ASSURE_SIZE_WRITE("RegisterZnCompanionBroker", "response", ret, sizeof(uint8_t), break);
          break;
        }

        brokers[broker_count].fd = broker_fd;
        brokers[broker_count].zn_index = index;
        broker_count++;

        ret = write_uint8_t(client_fd, 1);
        ASSURE_SIZE_WRITE("RegisterZnCompanionBroker", "response", ret, sizeof(uint8_t), break);
        break;
      }
    }

    close(client_fd);
  }

  for (size_t b = 0; b < broker_count; b++) {
    close(brokers[b].fd);
  }
  close(socket_fd);
  free_modules(&context);
  root_impl_cleanup();
}
