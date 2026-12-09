#ifndef ELFDETECT_H
#define ELFDETECT_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef enum {
    ELF_CLASS_NONE = 0,
    ELF_CLASS_32 = 1,
    ELF_CLASS_64 = 2
} ElfClass;

typedef enum {
    ELF_DATA_NONE = 0,
    ELF_DATA_LSB = 1,
    ELF_DATA_MSB = 2
} ElfData;

typedef enum {
    ELF_TYPE_NONE = 0,
    ELF_TYPE_REL = 1,
    ELF_TYPE_EXEC = 2,
    ELF_TYPE_DYN = 3,
    ELF_TYPE_CORE = 4
} ElfType;

typedef enum {
    ELF_MACHINE_NONE = 0,
    ELF_MACHINE_ARM = 40,
    ELF_MACHINE_AARCH64 = 183,
    ELF_MACHINE_X86 = 3,
    ELF_MACHINE_X86_64 = 62
} ElfMachine;

typedef enum {
    LIBC_UNKNOWN = 0,
    LIBC_GLIBC = 1,
    LIBC_BIONIC = 2,
    LIBC_MUSL = 3
} LibcType;

typedef struct {
    const char *name;
    const char *path;
    int found;
} LibraryInfo;

typedef struct {
    ElfClass class_;
    ElfData data;
    ElfType type;
    ElfMachine machine;
    const char *interpreter;
    LibraryInfo *needed;
    size_t needed_count;
    const char *rpath;
    const char *runpath;
    LibcType libc;
    int compatible;
    const char *error;
} ElfInfo;

typedef void (*LibraryCheckCallback)(const char *libname, int found, void *user_data);

ElfInfo *elfdetect_analyze(const char *path, LibraryCheckCallback check_cb, void *user_data);
void elfdetect_free(ElfInfo *info);
const char *elfdetect_class_str(ElfClass c);
const char *elfdetect_type_str(ElfType t);
const char *elfdetect_machine_str(ElfMachine m);
const char *elfdetect_libc_str(LibcType l);

#ifdef __cplusplus
}
#endif

#endif