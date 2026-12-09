#include <jni.h>
#include <string>
#include <vector>
#include <elfdetect.h>

struct JniElfInfo {
    ElfInfo *info;
    std::vector<std::string> needed_names;
    std::vector<int> needed_found;
    std::vector<std::string> needed_paths;
};

static JniElfInfo *toJniElfInfo(long ptr) {
    return reinterpret_cast<JniElfInfo *>(ptr);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_vscode_android_linuxcompat_ElfDetector_nativeAnalyze(JNIEnv *env, jclass, jstring path) {
    const char *cpath = env->GetStringUTFChars(path, nullptr);
    ElfInfo *info = elfdetect_analyze(cpath, nullptr, nullptr);
    env->ReleaseStringUTFChars(path, cpath);

    if (!info) return 0;

    JniElfInfo *jni_info = new JniElfInfo();
    jni_info->info = info;
    jni_info->needed_names.reserve(info->needed_count);
    jni_info->needed_found.reserve(info->needed_count);
    jni_info->needed_paths.reserve(info->needed_count);

    for (size_t i = 0; i < info->needed_count; i++) {
        jni_info->needed_names.push_back(info->needed[i].name ? info->needed[i].name : "");
        jni_info->needed_found.push_back(info->needed[i].found ? 1 : 0);
        jni_info->needed_paths.push_back(info->needed[i].path ? info->needed[i].path : "");
    }

    return reinterpret_cast<jlong>(jni_info);
}

extern "C" JNIEXPORT void JNICALL
Java_com_vscode_android_linuxcompat_ElfDetector_nativeFree(JNIEnv *, jclass, jlong ptr) {
    JniElfInfo *jni_info = toJniElfInfo(ptr);
    if (jni_info) {
        elfdetect_free(jni_info->info);
        delete jni_info;
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_vscode_android_linuxcompat_ElfDetector_nativeGetError(JNIEnv *env, jclass, jlong ptr) {
    JniElfInfo *jni_info = toJniElfInfo(ptr);
    if (!jni_info || !jni_info->info->error) return env->NewStringUTF("");
    return env->NewStringUTF(jni_info->info->error);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_vscode_android_linuxcompat_ElfDetector_nativeGetClass(JNIEnv *, jclass, jlong ptr) {
    JniElfInfo *jni_info = toJniElfInfo(ptr);
    return jni_info ? jni_info->info->class_ : 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_vscode_android_linuxcompat_ElfDetector_nativeGetType(JNIEnv *, jclass, jlong ptr) {
    JniElfInfo *jni_info = toJniElfInfo(ptr);
    return jni_info ? jni_info->info->type : 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_vscode_android_linuxcompat_ElfDetector_nativeGetMachine(JNIEnv *, jclass, jlong ptr) {
    JniElfInfo *jni_info = toJniElfInfo(ptr);
    return jni_info ? jni_info->info->machine : 0;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_vscode_android_linuxcompat_ElfDetector_nativeGetInterpreter(JNIEnv *env, jclass, jlong ptr) {
    JniElfInfo *jni_info = toJniElfInfo(ptr);
    if (!jni_info || !jni_info->info->interpreter) return env->NewStringUTF("");
    return env->NewStringUTF(jni_info->info->interpreter);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_vscode_android_linuxcompat_ElfDetector_nativeGetNeededCount(JNIEnv *, jclass, jlong ptr) {
    JniElfInfo *jni_info = toJniElfInfo(ptr);
    return jni_info ? (jint)jni_info->info->needed_count : 0;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_vscode_android_linuxcompat_ElfDetector_nativeGetNeededName(JNIEnv *env, jclass, jlong ptr, jint index) {
    JniElfInfo *jni_info = toJniElfInfo(ptr);
    if (!jni_info || index < 0 || (size_t)index >= jni_info->needed_names.size())
        return env->NewStringUTF("");
    return env->NewStringUTF(jni_info->needed_names[index].c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_vscode_android_linuxcompat_ElfDetector_nativeGetNeededFound(JNIEnv *, jclass, jlong ptr, jint index) {
    JniElfInfo *jni_info = toJniElfInfo(ptr);
    if (!jni_info || index < 0 || (size_t)index >= jni_info->needed_found.size())
        return 0;
    return jni_info->needed_found[index];
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_vscode_android_linuxcompat_ElfDetector_nativeGetNeededPath(JNIEnv *env, jclass, jlong ptr, jint index) {
    JniElfInfo *jni_info = toJniElfInfo(ptr);
    if (!jni_info || index < 0 || (size_t)index >= jni_info->needed_paths.size())
        return env->NewStringUTF("");
    return env->NewStringUTF(jni_info->needed_paths[index].c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_vscode_android_linuxcompat_ElfDetector_nativeGetRpath(JNIEnv *env, jclass, jlong ptr) {
    JniElfInfo *jni_info = toJniElfInfo(ptr);
    if (!jni_info || !jni_info->info->rpath) return env->NewStringUTF("");
    return env->NewStringUTF(jni_info->info->rpath);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_vscode_android_linuxcompat_ElfDetector_nativeGetRunpath(JNIEnv *env, jclass, jlong ptr) {
    JniElfInfo *jni_info = toJniElfInfo(ptr);
    if (!jni_info || !jni_info->info->runpath) return env->NewStringUTF("");
    return env->NewStringUTF(jni_info->info->runpath);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_vscode_android_linuxcompat_ElfDetector_nativeGetLibc(JNIEnv *, jclass, jlong ptr) {
    JniElfInfo *jni_info = toJniElfInfo(ptr);
    return jni_info ? jni_info->info->libc : 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_vscode_android_linuxcompat_ElfDetector_nativeGetCompatible(JNIEnv *, jclass, jlong ptr) {
    JniElfInfo *jni_info = toJniElfInfo(ptr);
    return (jni_info && jni_info->info->compatible) ? 1 : 0;
}