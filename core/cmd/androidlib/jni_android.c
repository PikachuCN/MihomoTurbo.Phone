#if defined(__ANDROID__)

#include <jni.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include "_cgo_export.h"

static pthread_mutex_t gJniLock = PTHREAD_MUTEX_INITIALIZER;
static JavaVM *gJavaVM = NULL;
static jclass gBridgeClass = NULL;
static jmethodID gOnCoreEventMethod = NULL;
static jmethodID gProtectSocketMethod = NULL;

static const char *kBridgeClassName = "com/mihomoturbo/phone/core/CoreBridge";

static void cache_bridge_refs(JNIEnv *env, jclass clazz) {
    if (env == NULL || clazz == NULL) {
        return;
    }
    jmethodID onEventMid = (*env)->GetStaticMethodID(
        env, clazz, "onCoreEvent", "(Ljava/lang/String;Ljava/lang/String;)V");
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        onEventMid = NULL;
    }

    jmethodID protectMid = (*env)->GetStaticMethodID(
        env, clazz, "protectSocket", "(I)Z");
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        protectMid = NULL;
    }

    jclass globalCls = (jclass)(*env)->NewGlobalRef(env, clazz);
    if (globalCls == NULL) {
        return;
    }

    jclass toDelete = NULL;
    pthread_mutex_lock(&gJniLock);
    if (gBridgeClass == NULL) {
        gBridgeClass = globalCls;
    } else {
        toDelete = globalCls;
    }
    if (onEventMid != NULL) {
        gOnCoreEventMethod = onEventMid;
    }
    if (protectMid != NULL) {
        gProtectSocketMethod = protectMid;
    }
    pthread_mutex_unlock(&gJniLock);

    if (toDelete != NULL) {
        (*env)->DeleteGlobalRef(env, toDelete);
    }
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)reserved;
    pthread_mutex_lock(&gJniLock);
    gJavaVM = vm;
    pthread_mutex_unlock(&gJniLock);

    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK || env == NULL) {
        return JNI_VERSION_1_6;
    }

    jclass localCls = (*env)->FindClass(env, kBridgeClassName);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return JNI_VERSION_1_6;
    }
    if (localCls != NULL) {
        cache_bridge_refs(env, localCls);
        (*env)->DeleteLocalRef(env, localCls);
    }
    return JNI_VERSION_1_6;
}

// Convert a Java jstring (UTF-16) to a freshly malloc'd standard UTF-8 C string.
// Using UTF-16 avoids Android ART Modified-UTF-8 aborts on 4-byte supplementary code points.
static char *jstring_to_utf8(JNIEnv *env, jstring jstr) {
    if (jstr == NULL) {
        char *empty = (char *)malloc(1);
        if (empty != NULL) {
            empty[0] = '\0';
        }
        return empty;
    }
    jsize utf16Len = (*env)->GetStringLength(env, jstr);
    const jchar *chars = (*env)->GetStringChars(env, jstr, NULL);
    if (chars == NULL) {
        char *empty = (char *)malloc(1);
        if (empty != NULL) {
            empty[0] = '\0';
        }
        return empty;
    }

    // Worst-case UTF-8 expansion from UTF-16 is 3 bytes per jchar (4 bytes per surrogate pair = 2 bytes/jchar).
    size_t cap = (size_t)utf16Len * 3 + 1;
    char *out = (char *)malloc(cap);
    if (out == NULL) {
        (*env)->ReleaseStringChars(env, jstr, chars);
        return NULL;
    }

    size_t pos = 0;
    for (jsize i = 0; i < utf16Len; i++) {
        uint32_t cp = (uint32_t)chars[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && (i + 1) < utf16Len) {
            uint32_t lo = (uint32_t)chars[i + 1];
            if (lo >= 0xDC00 && lo <= 0xDFFF) {
                cp = 0x10000 + (((cp - 0xD800) << 10) | (lo - 0xDC00));
                i++;
            } else {
                cp = 0xFFFD;
            }
        } else if (cp >= 0xDC00 && cp <= 0xDFFF) {
            cp = 0xFFFD;
        }

        if (cp <= 0x7F) {
            out[pos++] = (char)cp;
        } else if (cp <= 0x7FF) {
            out[pos++] = (char)(0xC0 | (cp >> 6));
            out[pos++] = (char)(0x80 | (cp & 0x3F));
        } else if (cp <= 0xFFFF) {
            out[pos++] = (char)(0xE0 | (cp >> 12));
            out[pos++] = (char)(0x80 | ((cp >> 6) & 0x3F));
            out[pos++] = (char)(0x80 | (cp & 0x3F));
        } else {
            out[pos++] = (char)(0xF0 | (cp >> 18));
            out[pos++] = (char)(0x80 | ((cp >> 12) & 0x3F));
            out[pos++] = (char)(0x80 | ((cp >> 6) & 0x3F));
            out[pos++] = (char)(0x80 | (cp & 0x3F));
        }
    }
    out[pos] = '\0';

    (*env)->ReleaseStringChars(env, jstr, chars);
    return out;
}

// Convert a standard UTF-8 C string to a Java jstring via UTF-16 NewString,
// safely handling 4-byte UTF-8 sequences without triggering ART Modified-UTF-8 CheckJNI crashes.
static jstring utf8_to_jstring(JNIEnv *env, const char *utf8) {
    const jchar empty = 0;
    if (utf8 == NULL) {
        return (*env)->NewString(env, &empty, 0);
    }
    size_t byteLen = strlen(utf8);
    if (byteLen == 0) {
        return (*env)->NewString(env, &empty, 0);
    }

    jchar *buf = (jchar *)malloc((byteLen + 1) * sizeof(jchar));
    if (buf == NULL) {
        return (*env)->NewStringUTF(env, "");
    }

    size_t outLen = 0;
    const unsigned char *s = (const unsigned char *)utf8;
    size_t i = 0;
    while (i < byteLen) {
        uint32_t cp = 0xFFFD;
        unsigned char c = s[i];
        if (c < 0x80) {
            cp = c;
            i += 1;
        } else if ((c & 0xE0) == 0xC0 && i + 1 < byteLen &&
                   (s[i + 1] & 0xC0) == 0x80) {
            cp = ((uint32_t)(c & 0x1F) << 6) | (uint32_t)(s[i + 1] & 0x3F);
            if (cp < 0x80) {
                cp = 0xFFFD;
            }
            i += 2;
        } else if ((c & 0xF0) == 0xE0 && i + 2 < byteLen &&
                   (s[i + 1] & 0xC0) == 0x80 && (s[i + 2] & 0xC0) == 0x80) {
            cp = ((uint32_t)(c & 0x0F) << 12) |
                 ((uint32_t)(s[i + 1] & 0x3F) << 6) |
                 (uint32_t)(s[i + 2] & 0x3F);
            if (cp < 0x800 || (cp >= 0xD800 && cp <= 0xDFFF)) {
                cp = 0xFFFD;
            }
            i += 3;
        } else if ((c & 0xF8) == 0xF0 && i + 3 < byteLen &&
                   (s[i + 1] & 0xC0) == 0x80 && (s[i + 2] & 0xC0) == 0x80 &&
                   (s[i + 3] & 0xC0) == 0x80) {
            cp = ((uint32_t)(c & 0x07) << 18) |
                 ((uint32_t)(s[i + 1] & 0x3F) << 12) |
                 ((uint32_t)(s[i + 2] & 0x3F) << 6) |
                 (uint32_t)(s[i + 3] & 0x3F);
            if (cp < 0x10000 || cp > 0x10FFFF) {
                cp = 0xFFFD;
            }
            i += 4;
        } else {
            cp = 0xFFFD;
            i += 1;
        }

        if (cp <= 0xFFFF) {
            buf[outLen++] = (jchar)cp;
        } else {
            cp -= 0x10000;
            buf[outLen++] = (jchar)(0xD800 | (cp >> 10));
            buf[outLen++] = (jchar)(0xDC00 | (cp & 0x3FF));
        }
    }

    jstring res = (*env)->NewString(env, buf, (jsize)outLen);
    free(buf);
    return res;
}

static JNIEnv *attach_current_thread(JavaVM *vm, int *didAttach) {
    *didAttach = 0;
    if (vm == NULL) {
        return NULL;
    }
    JNIEnv *env = NULL;
    jint status = (*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6);
    if (status == JNI_OK) {
        return env;
    }
    if (status == JNI_EDETACHED) {
        if ((*vm)->AttachCurrentThread(vm, &env, NULL) == JNI_OK && env != NULL) {
            *didAttach = 1;
            return env;
        }
    }
    return NULL;
}

// Called from Go goroutines to deliver asynchronous JSON events to Kotlin CoreBridge.onCoreEvent.
void mt_emit_core_event(const char *eventType, const char *payloadJson) {
    JavaVM *vm = NULL;
    jclass cls = NULL;
    jmethodID mid = NULL;

    pthread_mutex_lock(&gJniLock);
    vm = gJavaVM;
    cls = gBridgeClass;
    mid = gOnCoreEventMethod;
    pthread_mutex_unlock(&gJniLock);

    if (vm == NULL || cls == NULL || mid == NULL) {
        return;
    }

    int didAttach = 0;
    JNIEnv *env = attach_current_thread(vm, &didAttach);
    if (env == NULL) {
        return;
    }

    jstring jType = utf8_to_jstring(env, eventType != NULL ? eventType : "");
    jstring jPayload = utf8_to_jstring(env, payloadJson != NULL ? payloadJson : "");
    if (jType != NULL && jPayload != NULL) {
        (*env)->CallStaticVoidMethod(env, cls, mid, jType, jPayload);
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
    }
    if (jType != NULL) {
        (*env)->DeleteLocalRef(env, jType);
    }
    if (jPayload != NULL) {
        (*env)->DeleteLocalRef(env, jPayload);
    }
    if (didAttach) {
        (*vm)->DetachCurrentThread(vm);
    }
}

// Called from Go dialer.DefaultSocketHook to invoke Android VpnService.protect(fd).
int mt_protect_socket(int fd) {
    JavaVM *vm = NULL;
    jclass cls = NULL;
    jmethodID mid = NULL;

    pthread_mutex_lock(&gJniLock);
    vm = gJavaVM;
    cls = gBridgeClass;
    mid = gProtectSocketMethod;
    pthread_mutex_unlock(&gJniLock);

    if (vm == NULL || cls == NULL || mid == NULL) {
        return 0;
    }

    int didAttach = 0;
    JNIEnv *env = attach_current_thread(vm, &didAttach);
    if (env == NULL) {
        return 0;
    }

    jboolean ok = (*env)->CallStaticBooleanMethod(env, cls, mid, (jint)fd);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        ok = JNI_FALSE;
    }
    if (didAttach) {
        (*vm)->DetachCurrentThread(vm);
    }
    return ok == JNI_TRUE ? 1 : 0;
}

// --- JNI Exports for com.mihomoturbo.phone.core.CoreBridge ---

JNIEXPORT jstring JNICALL
Java_com_mihomoturbo_phone_core_CoreBridge_nativeInit(
    JNIEnv *env,
    jclass clazz,
    jstring dataDir,
    jstring bundledGeoPath,
    jbyteArray vaultMasterKey
) {
    if (gJavaVM == NULL) {
        JavaVM *vm = NULL;
        if ((*env)->GetJavaVM(env, &vm) == JNI_OK && vm != NULL) {
            pthread_mutex_lock(&gJniLock);
            if (gJavaVM == NULL) {
                gJavaVM = vm;
            }
            pthread_mutex_unlock(&gJniLock);
        }
    }
    cache_bridge_refs(env, clazz);

    char *cDataDir = jstring_to_utf8(env, dataDir);
    char *cGeoPath = jstring_to_utf8(env, bundledGeoPath);

    jbyte *keyBytes = NULL;
    jsize keyLen = 0;
    if (vaultMasterKey != NULL) {
        keyLen = (*env)->GetArrayLength(env, vaultMasterKey);
        if (keyLen > 0) {
            keyBytes = (*env)->GetByteArrayElements(env, vaultMasterKey, NULL);
        }
    }

    char *resJson = goNativeInit(cDataDir, cGeoPath, (char *)keyBytes, (int)keyLen);

    if (keyBytes != NULL) {
        (*env)->ReleaseByteArrayElements(env, vaultMasterKey, keyBytes, JNI_ABORT);
    }
    free(cDataDir);
    free(cGeoPath);

    jstring jRes = utf8_to_jstring(env, resJson != NULL ? resJson : "{\"ok\":false,\"error\":\"empty init response\"}");
    free(resJson);
    return jRes;
}

JNIEXPORT jstring JNICALL
Java_com_mihomoturbo_phone_core_CoreBridge_nativeCall(
    JNIEnv *env,
    jclass clazz,
    jstring method,
    jstring payloadJson
) {
    (void)clazz;
    char *cMethod = jstring_to_utf8(env, method);
    char *cPayload = jstring_to_utf8(env, payloadJson);

    char *resJson = goNativeCall(cMethod, cPayload);

    free(cMethod);
    free(cPayload);

    jstring jRes = utf8_to_jstring(env, resJson != NULL ? resJson : "{\"ok\":false,\"error\":\"empty rpc response\"}");
    free(resJson);
    return jRes;
}

JNIEXPORT jstring JNICALL
Java_com_mihomoturbo_phone_core_CoreBridge_nativeStartCore(
    JNIEnv *env,
    jclass clazz,
    jint tunFd
) {
    (void)clazz;
    char *resJson = goNativeStartCore((int)tunFd);
    jstring jRes = utf8_to_jstring(env, resJson != NULL ? resJson : "{\"ok\":false,\"error\":\"empty start response\"}");
    free(resJson);
    return jRes;
}

JNIEXPORT jstring JNICALL
Java_com_mihomoturbo_phone_core_CoreBridge_nativeStopCore(
    JNIEnv *env,
    jclass clazz
) {
    (void)clazz;
    char *resJson = goNativeStopCore();
    jstring jRes = utf8_to_jstring(env, resJson != NULL ? resJson : "{\"ok\":false,\"error\":\"empty stop response\"}");
    free(resJson);
    return jRes;
}

#endif // defined(__ANDROID__)
