#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <grp.h>
#include <poll.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>
#include "sba_crypto.h"
#include "sba_tar_fd.h"

JNIEXPORT jboolean JNICALL
Java_com_revbackup_core_sba_RevNativeBridge_nativeAvailable(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    sba_crypto_init();
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL
Java_com_revbackup_core_sba_RevNativeBridge_nativeCrc32(JNIEnv *env, jclass clazz, jbyteArray data) {
    (void)clazz;
    if (!data) return 0;
    jsize len = (*env)->GetArrayLength(env, data);
    jbyte *ptr = (*env)->GetByteArrayElements(env, data, NULL);
    uint32_t crc = sba_crc32((const uint8_t *)ptr, (size_t)len);
    (*env)->ReleaseByteArrayElements(env, data, ptr, JNI_ABORT);
    return (jint)crc;
}

JNIEXPORT jbyteArray JNICALL
Java_com_revbackup_core_sba_RevNativeBridge_nativeArgon2idDerive(
    JNIEnv *env, jclass clazz,
    jbyteArray password, jbyteArray salt,
    jint iterations, jint memoryKib, jint parallelism, jint outLen
) {
    (void)clazz;
    if (!password || !salt || outLen < 16 || outLen > 128) return NULL;
    jsize plen = (*env)->GetArrayLength(env, password);
    jsize slen = (*env)->GetArrayLength(env, salt);
    if (slen != (jsize)SBA_SALT_LEN) return NULL;
    jbyte *pptr = (*env)->GetByteArrayElements(env, password, NULL);
    jbyte *sptr = (*env)->GetByteArrayElements(env, salt, NULL);
    uint8_t out[128];
    int rc = sba_argon2id_derive(
        (const char *)pptr, (size_t)plen,
        (const uint8_t *)sptr,
        (uint32_t)iterations, (uint32_t)memoryKib, (uint32_t)parallelism,
        out, (size_t)outLen
    );
    (*env)->ReleaseByteArrayElements(env, password, pptr, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, salt, sptr, JNI_ABORT);
    if (rc != 0) return NULL;
    jbyteArray res = (*env)->NewByteArray(env, outLen);
    if (res) (*env)->SetByteArrayRegion(env, res, 0, outLen, (const jbyte *)out);
    memset(out, 0, sizeof(out));
    return res;
}

JNIEXPORT jbyteArray JNICALL
Java_com_revbackup_core_sba_RevNativeBridge_nativeAegis256SealChunk(
    JNIEnv *env, jclass clazz,
    jbyteArray key, jbyteArray nonceSeed,
    jlong entryOrder, jbyteArray entryNameUtf8, jlong chunkIndex,
    jbyteArray plain
) {
    (void)clazz;
    if (!key || !nonceSeed || !entryNameUtf8 || !plain) return NULL;
    if ((*env)->GetArrayLength(env, key) != 32 || (*env)->GetArrayLength(env, nonceSeed) != 16) return NULL;
    jsize nlen = (*env)->GetArrayLength(env, entryNameUtf8);
    jsize plen = (*env)->GetArrayLength(env, plain);
    jbyte *kptr = (*env)->GetByteArrayElements(env, key, NULL);
    jbyte *nptr = (*env)->GetByteArrayElements(env, nonceSeed, NULL);
    jbyte *eptr = (*env)->GetByteArrayElements(env, entryNameUtf8, NULL);
    jbyte *pptr = (*env)->GetByteArrayElements(env, plain, NULL);
    size_t clen = (size_t)plen + SBA_AEGIS_TAG_LEN;
    uint8_t *cbuf = (uint8_t *)malloc(clen);
    jbyteArray res = NULL;
    if (cbuf && sba_aegis256_seal_chunk(
            (const uint8_t *)kptr, (const uint8_t *)nptr,
            (uint64_t)entryOrder, (const uint8_t *)eptr, (size_t)nlen, (uint64_t)chunkIndex,
            (const uint8_t *)pptr, (size_t)plen, cbuf) == 0) {
        res = (*env)->NewByteArray(env, (jsize)clen);
        if (res) (*env)->SetByteArrayRegion(env, res, 0, (jsize)clen, (const jbyte *)cbuf);
    }
    free(cbuf);
    (*env)->ReleaseByteArrayElements(env, key, kptr, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, nonceSeed, nptr, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, entryNameUtf8, eptr, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, plain, pptr, JNI_ABORT);
    return res;
}

JNIEXPORT jbyteArray JNICALL
Java_com_revbackup_core_sba_RevNativeBridge_nativeAegis256OpenChunk(
    JNIEnv *env, jclass clazz,
    jbyteArray key, jbyteArray nonceSeed,
    jlong entryOrder, jbyteArray entryNameUtf8, jlong chunkIndex,
    jbyteArray cipherWithTag
) {
    (void)clazz;
    if (!key || !nonceSeed || !entryNameUtf8 || !cipherWithTag) return NULL;
    if ((*env)->GetArrayLength(env, key) != 32 || (*env)->GetArrayLength(env, nonceSeed) != 16) return NULL;
    jsize nlen = (*env)->GetArrayLength(env, entryNameUtf8);
    jsize clen = (*env)->GetArrayLength(env, cipherWithTag);
    if (clen < (jsize)SBA_AEGIS_TAG_LEN) return NULL;
    size_t plen = (size_t)clen - SBA_AEGIS_TAG_LEN;
    jbyte *kptr = (*env)->GetByteArrayElements(env, key, NULL);
    jbyte *nptr = (*env)->GetByteArrayElements(env, nonceSeed, NULL);
    jbyte *eptr = (*env)->GetByteArrayElements(env, entryNameUtf8, NULL);
    jbyte *cptr = (*env)->GetByteArrayElements(env, cipherWithTag, NULL);
    uint8_t *pbuf = (uint8_t *)malloc(plen > 0 ? plen : 1);
    jbyteArray res = NULL;
    if (pbuf && sba_aegis256_open_chunk(
            (const uint8_t *)kptr, (const uint8_t *)nptr,
            (uint64_t)entryOrder, (const uint8_t *)eptr, (size_t)nlen, (uint64_t)chunkIndex,
            (const uint8_t *)cptr, (size_t)clen, pbuf) == 0) {
        res = (*env)->NewByteArray(env, (jsize)plen);
        if (res && plen > 0) (*env)->SetByteArrayRegion(env, res, 0, (jsize)plen, (const jbyte *)pbuf);
    }
    free(pbuf);
    (*env)->ReleaseByteArrayElements(env, key, kptr, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, nonceSeed, nptr, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, entryNameUtf8, eptr, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, cipherWithTag, cptr, JNI_ABORT);
    return res;
}

JNIEXPORT jlong JNICALL
Java_com_revbackup_core_sba_RevNativeBridge_nativeCreateProgressHandle(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    return (jlong)(intptr_t)sba_progress_create();
}

JNIEXPORT jlongArray JNICALL
Java_com_revbackup_core_sba_RevNativeBridge_nativeReadProgress(JNIEnv *env, jclass clazz, jlong handle) {
    (void)clazz;
    sba_progress_t *p = (sba_progress_t *)(intptr_t)handle;
    jlong vals[5] = { 0, 0, 0, 1, -1 };
    if (p) {
        vals[0] = (jlong)atomic_load(&p->bytes_processed);
        vals[1] = (jlong)atomic_load(&p->entries_processed);
        vals[2] = (jlong)atomic_load(&p->warnings);
        vals[3] = (jlong)atomic_load(&p->done);
        vals[4] = (jlong)atomic_load(&p->error_code);
    }
    jlongArray arr = (*env)->NewLongArray(env, 5);
    if (arr) (*env)->SetLongArrayRegion(env, arr, 0, 5, vals);
    return arr;
}

JNIEXPORT jstring JNICALL
Java_com_revbackup_core_sba_RevNativeBridge_nativeReadProgressError(JNIEnv *env, jclass clazz, jlong handle) {
    (void)clazz;
    sba_progress_t *p = (sba_progress_t *)(intptr_t)handle;
    if (!p || p->error_msg[0] == '\0') return (*env)->NewStringUTF(env, "");
    return (*env)->NewStringUTF(env, p->error_msg);
}

JNIEXPORT void JNICALL
Java_com_revbackup_core_sba_RevNativeBridge_nativeCancelProgress(JNIEnv *env, jclass clazz, jlong handle) {
    (void)env; (void)clazz;
    sba_progress_cancel((sba_progress_t *)(intptr_t)handle);
}

JNIEXPORT void JNICALL
Java_com_revbackup_core_sba_RevNativeBridge_nativeDestroyProgressHandle(JNIEnv *env, jclass clazz, jlong handle) {
    (void)env; (void)clazz;
    sba_progress_destroy((sba_progress_t *)(intptr_t)handle);
}

static const char **copy_jstring_array(JNIEnv *env, jobjectArray arr, int *out_count) {
    if (!arr) { *out_count = 0; return NULL; }
    int n = (*env)->GetArrayLength(env, arr);
    const char **out = (const char **)calloc((size_t)(n > 0 ? n : 1), sizeof(char *));
    if (!out) { *out_count = 0; return NULL; }
    for (int i = 0; i < n; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, arr, i);
        if (s) {
            const char *c = (*env)->GetStringUTFChars(env, s, NULL);
            out[i] = c ? strdup(c) : strdup("");
            if (c) (*env)->ReleaseStringUTFChars(env, s, c);
            (*env)->DeleteLocalRef(env, s);
        } else {
            out[i] = strdup("");
        }
    }
    *out_count = n;
    return out;
}

static void free_cstr_array(const char **arr, int n) {
    if (!arr) return;
    for (int i = 0; i < n; i++) free((void *)arr[i]);
    free(arr);
}

JNIEXPORT jint JNICALL
Java_com_revbackup_core_sba_RevNativeBridge_nativePackTreeToFd(
    JNIEnv *env, jclass clazz,
    jint outFd,
    jobjectArray sourceDirs,
    jobjectArray entryNames,
    jboolean excludeCache,
    jint zstdLevel,
    jint encMethod,
    jstring passphrase,
    jint argon2Iters,
    jint argon2MemKib,
    jint argon2Par,
    jint chunkSize,
    jstring archiveMetaJson,
    jlong progressHandle
) {
    (void)clazz;
    int sc = 0, ec = 0;
    const char **sdirs = copy_jstring_array(env, sourceDirs, &sc);
    const char **enames = copy_jstring_array(env, entryNames, &ec);
    const char *pass = passphrase ? (*env)->GetStringUTFChars(env, passphrase, NULL) : NULL;
    const char *meta = archiveMetaJson ? (*env)->GetStringUTFChars(env, archiveMetaJson, NULL) : NULL;
    int n = (sc < ec) ? sc : ec;
    int rc = sba_pack_trees_to_fd(
        (int)outFd, sdirs, enames, n,
        excludeCache ? 1 : 0, (int)zstdLevel, (int)encMethod, pass,
        (uint32_t)argon2Iters, (uint32_t)argon2MemKib, (uint32_t)argon2Par,
        (uint32_t)chunkSize, meta,
        (sba_progress_t *)(intptr_t)progressHandle
    );
    if (meta) (*env)->ReleaseStringUTFChars(env, archiveMetaJson, meta);
    if (pass) (*env)->ReleaseStringUTFChars(env, passphrase, pass);
    free_cstr_array(enames, ec);
    free_cstr_array(sdirs, sc);
    return (jint)rc;
}

JNIEXPORT jint JNICALL
Java_com_revbackup_core_sba_RevNativeBridge_nativeUnpackFdToTree(
    JNIEnv *env, jclass clazz,
    jint inFd,
    jobjectArray entryNames,
    jobjectArray targetDirs,
    jstring passphrase,
    jint targetUid,
    jint targetGid,
    jint cacheGid,
    jboolean restoreSelinux,
    jlong progressHandle
) {
    (void)clazz;
    int ec = 0, tc = 0;
    const char **enames = copy_jstring_array(env, entryNames, &ec);
    const char **tdirs = copy_jstring_array(env, targetDirs, &tc);
    const char *pass = passphrase ? (*env)->GetStringUTFChars(env, passphrase, NULL) : NULL;
    int n = (ec < tc) ? ec : tc;
    int rc = sba_unpack_fd_to_trees(
        (int)inFd, enames, tdirs, n, pass,
        (int)targetUid, (int)targetGid, (int)cacheGid,
        restoreSelinux ? 1 : 0,
        (sba_progress_t *)(intptr_t)progressHandle
    );
    if (pass) (*env)->ReleaseStringUTFChars(env, passphrase, pass);
    free_cstr_array(tdirs, tc);
    free_cstr_array(enames, ec);
    return (jint)rc;
}

static int64_t monotonic_ms(void) {
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) return 0;
    return (int64_t)ts.tv_sec * 1000LL + (int64_t)(ts.tv_nsec / 1000000L);
}

static char **copy_jstring_null_terminated(JNIEnv *env, jobjectArray arr) {
    if (!arr) return NULL;
    jsize n = (*env)->GetArrayLength(env, arr);
    if (n <= 0 || n > 1024) return NULL;
    char **out = (char **)calloc((size_t)n + 1, sizeof(char *));
    if (!out) return NULL;
    for (jsize i = 0; i < n; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, arr, i);
        if (!s) {
            out[i] = strdup("");
        } else {
            const char *u = (*env)->GetStringUTFChars(env, s, NULL);
            out[i] = u ? strdup(u) : strdup("");
            if (u) (*env)->ReleaseStringUTFChars(env, s, u);
            (*env)->DeleteLocalRef(env, s);
        }
        if (!out[i]) {
            for (jsize j = 0; j < i; j++) free(out[j]);
            free(out);
            return NULL;
        }
    }
    out[n] = NULL;
    return out;
}

static void free_null_terminated(char **arr) {
    if (!arr) return;
    for (size_t i = 0; arr[i] != NULL; i++) free(arr[i]);
    free(arr);
}

/*
 * Spawns `/system/bin/app_process*` directly under an application UID/GID via
 * `fork() -> setgroups(0, NULL) -> setresgid() -> setresuid() -> execve()`,
 * ensuring kernel `f_cred` is already `uid` BEFORE `app_process` opens `/dev/binder`.
 *
 * Security invariants:
 * - Only `/system/bin/app_process*` paths are permitted (never arbitrary executables).
 * - Only application UIDs (`>= 10000`) are permitted (never root/system/shell).
 * - Zero heap allocations or JNI calls between `fork()` and `execve()`.
 *
 * Returns `"<exitCode>\n<combined stdout+stderr>"`, or NULL on hard fork/pipe error.
 */
JNIEXPORT jstring JNICALL
Java_com_revbackup_core_sba_RevNativeBridge_nativeExecAppProcessAsUid(
    JNIEnv *env, jclass clazz,
    jint uid,
    jint gid,
    jstring execPath,
    jobjectArray argvArr,
    jobjectArray envpArr,
    jint timeoutSec) {
    (void)clazz;
    if (!execPath || !argvArr || !envpArr) return NULL;
    if (uid < 10000 || gid < 10000) return NULL;

    const char *rawExec = (*env)->GetStringUTFChars(env, execPath, NULL);
    if (!rawExec) return NULL;
    char *c_exec = strdup(rawExec);
    (*env)->ReleaseStringUTFChars(env, execPath, rawExec);
    if (!c_exec) return NULL;

    const char *allowedPrefix = "/system/bin/app_process";
    if (strncmp(c_exec, allowedPrefix, strlen(allowedPrefix)) != 0 ||
        strstr(c_exec, "..") != NULL) {
        free(c_exec);
        return NULL;
    }

    char **c_argv = copy_jstring_null_terminated(env, argvArr);
    char **c_envp = copy_jstring_null_terminated(env, envpArr);
    if (!c_argv || !c_envp) {
        free_null_terminated(c_argv);
        free_null_terminated(c_envp);
        free(c_exec);
        return NULL;
    }

    int pipefd[2];
    if (pipe2(pipefd, O_CLOEXEC) != 0) {
        free_null_terminated(c_argv);
        free_null_terminated(c_envp);
        free(c_exec);
        return NULL;
    }

    long maxFd = sysconf(_SC_OPEN_MAX);
    if (maxFd < 256) maxFd = 256;
    if (maxFd > 4096) maxFd = 4096;

    pid_t pid = fork();
    if (pid < 0) {
        close(pipefd[0]);
        close(pipefd[1]);
        free_null_terminated(c_argv);
        free_null_terminated(c_envp);
        free(c_exec);
        return NULL;
    }

    if (pid == 0) {
        /* Child process: async-signal-safe syscalls ONLY until execve! */
        int dn = open("/dev/null", O_RDONLY);
        if (dn >= 0) {
            dup2(dn, STDIN_FILENO);
            if (dn > STDERR_FILENO) close(dn);
        }
        dup2(pipefd[1], STDOUT_FILENO);
        dup2(pipefd[1], STDERR_FILENO);

        for (int fd = 3; fd < (int)maxFd; fd++) {
            close(fd);
        }

        signal(SIGPIPE, SIG_DFL);
        signal(SIGINT, SIG_DFL);
        signal(SIGTERM, SIG_DFL);
        signal(SIGCHLD, SIG_DFL);

        if (setgroups(0, NULL) != 0) {
            const char *msg = "REVPROXY_ENV_ERR:native setgroups(0) failed\n";
            (void)write(STDERR_FILENO, msg, strlen(msg));
            _exit(126);
        }
        if (setresgid((gid_t)gid, (gid_t)gid, (gid_t)gid) != 0) {
            const char *msg = "REVPROXY_ENV_ERR:native setresgid failed\n";
            (void)write(STDERR_FILENO, msg, strlen(msg));
            _exit(126);
        }
        if (setresuid((uid_t)uid, (uid_t)uid, (uid_t)uid) != 0) {
            const char *msg = "REVPROXY_ENV_ERR:native setresuid failed\n";
            (void)write(STDERR_FILENO, msg, strlen(msg));
            _exit(126);
        }

        execve(c_exec, c_argv, c_envp);
        const char *emsg = "REVPROXY_ENV_ERR:native execve app_process failed\n";
        (void)write(STDERR_FILENO, emsg, strlen(emsg));
        _exit(127);
    }

    /* Parent process */
    close(pipefd[1]);
    int flags = fcntl(pipefd[0], F_GETFL, 0);
    if (flags >= 0) fcntl(pipefd[0], F_SETFL, flags | O_NONBLOCK);

    int boundedTimeout = timeoutSec;
    if (boundedTimeout < 5) boundedTimeout = 5;
    if (boundedTimeout > 600) boundedTimeout = 600;
    int64_t deadline = monotonic_ms() + (int64_t)boundedTimeout * 1000LL;

    const size_t maxCapture = 128 * 1024;
    char *outBuf = (char *)malloc(maxCapture + 64);
    size_t outLen = 0;
    int timedOut = 0;

    if (outBuf) {
        char tmp[4096];
        for (;;) {
            int64_t now = monotonic_ms();
            int64_t rem = deadline - now;
            if (rem <= 0) {
                timedOut = 1;
                break;
            }
            int pollMs = (rem > 1000) ? 1000 : (int)rem;
            struct pollfd pfd;
            pfd.fd = pipefd[0];
            pfd.events = POLLIN | POLLHUP | POLLERR;
            pfd.revents = 0;
            int pr = poll(&pfd, 1, pollMs);
            if (pr < 0) {
                if (errno == EINTR) continue;
                break;
            }
            if (pr == 0) continue;
            ssize_t n = read(pipefd[0], tmp, sizeof(tmp));
            if (n > 0) {
                if (outLen < maxCapture) {
                    size_t take = (size_t)n;
                    if (outLen + take > maxCapture) take = maxCapture - outLen;
                    memcpy(outBuf + outLen, tmp, take);
                    outLen += take;
                }
            } else if (n == 0) {
                break;
            } else {
                if (errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR) continue;
                break;
            }
        }
        outBuf[outLen] = '\0';
    }
    close(pipefd[0]);

    if (timedOut) {
        kill(pid, SIGKILL);
    }

    int status = 0;
    while (waitpid(pid, &status, 0) < 0) {
        if (errno != EINTR) break;
    }

    int exitCode = -1;
    if (timedOut) {
        exitCode = 124;
    } else if (WIFEXITED(status)) {
        exitCode = WEXITSTATUS(status);
    } else if (WIFSIGNALED(status)) {
        exitCode = 128 + WTERMSIG(status);
    }

    char header[32];
    int hlen = snprintf(header, sizeof(header), "%d\n", exitCode);
    size_t totalLen = (size_t)(hlen > 0 ? hlen : 0) + outLen;
    char *combined = (char *)malloc(totalLen + 1);
    jstring result = NULL;
    if (combined) {
        if (hlen > 0) memcpy(combined, header, (size_t)hlen);
        if (outBuf && outLen > 0) memcpy(combined + (hlen > 0 ? hlen : 0), outBuf, outLen);
        combined[totalLen] = '\0';
        result = (*env)->NewStringUTF(env, combined);
        free(combined);
    }

    free(outBuf);
    free_null_terminated(c_argv);
    free_null_terminated(c_envp);
    free(c_exec);
    return result;
}
