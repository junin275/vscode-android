#include "elfdetect.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <fcntl.h>
#include <unistd.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <elf.h>

#define MAX_NEEDED 64
#define MAX_PATH_LEN 4096

static const char *elf_class_str(ElfClass c) {
    switch (c) {
        case ELF_CLASS_32: return "ELF32";
        case ELF_CLASS_64: return "ELF64";
        default: return "UNKNOWN";
    }
}

static const char *elf_type_str(ElfType t) {
    switch (t) {
        case ELF_TYPE_REL: return "REL";
        case ELF_TYPE_EXEC: return "EXEC";
        case ELF_TYPE_DYN: return "DYN";
        case ELF_TYPE_CORE: return "CORE";
        default: return "UNKNOWN";
    }
}

static const char *elf_machine_str(ElfMachine m) {
    switch (m) {
        case ELF_MACHINE_ARM: return "ARM";
        case ELF_MACHINE_AARCH64: return "AARCH64";
        case ELF_MACHINE_X86: return "X86";
        case ELF_MACHINE_X86_64: return "X86_64";
        default: return "UNKNOWN";
    }
}

static const char *elf_libc_str(LibcType l) {
    switch (l) {
        case LIBC_GLIBC: return "glibc";
        case LIBC_BIONIC: return "bionic";
        case LIBC_MUSL: return "musl";
        default: return "unknown";
    }
}

const char *elfdetect_class_str(ElfClass c) { return elf_class_str(c); }
const char *elfdetect_type_str(ElfType t) { return elf_type_str(t); }
const char *elfdetect_machine_str(ElfMachine m) { return elf_machine_str(m); }
const char *elfdetect_libc_str(LibcType l) { return elf_libc_str(l); }

static int is_glibc_interpreter(const char *interp) {
    if (!interp) return 0;
    return (strstr(interp, "ld-linux") != NULL) ||
           (strstr(interp, "ld.so") != NULL && strstr(interp, "musl") == NULL);
}

static int is_bionic_interpreter(const char *interp) {
    if (!interp) return 0;
    return (strstr(interp, "linker") != NULL) ||
           (strstr(interp, "ld-android") != NULL);
}

static int is_musl_interpreter(const char *interp) {
    if (!interp) return 0;
    return (strstr(interp, "ld-musl") != NULL);
}

static LibcType detect_libc_from_interpreter(const char *interp) {
    if (is_glibc_interpreter(interp)) return LIBC_GLIBC;
    if (is_bionic_interpreter(interp)) return LIBC_BIONIC;
    if (is_musl_interpreter(interp)) return LIBC_MUSL;
    return LIBC_UNKNOWN;
}

static LibcType detect_libc_from_needed(LibraryInfo *needed, size_t count) {
    int has_glibc = 0, has_bionic = 0, has_musl = 0;
    for (size_t i = 0; i < count; i++) {
        const char *name = needed[i].name;
        if (strcmp(name, "libc.so.6") == 0) has_glibc = 1;
        else if (strcmp(name, "libc.so") == 0) has_bionic = 1;
        else if (strcmp(name, "libc.musl-") == 0 || strstr(name, "musl") == name) has_musl = 1;
    }
    if (has_glibc) return LIBC_GLIBC;
    if (has_bionic) return LIBC_BIONIC;
    if (has_musl) return LIBC_MUSL;
    return LIBC_UNKNOWN;
}

static ElfInfo *alloc_elfinfo() {
    ElfInfo *info = calloc(1, sizeof(ElfInfo));
    info->needed = calloc(MAX_NEEDED, sizeof(LibraryInfo));
    return info;
}

static void free_elfinfo(ElfInfo *info) {
    if (!info) return;
    free((void *)info->interpreter);
    free((void *)info->rpath);
    free((void *)info->runpath);
    free((void *)info->error);
    if (info->needed) {
        for (size_t i = 0; i < info->needed_count; i++) {
            free((void *)info->needed[i].name);
            free((void *)info->needed[i].path);
        }
        free(info->needed);
    }
    free(info);
}

ElfInfo *elfdetect_analyze(const char *path, LibraryCheckCallback check_cb, void *user_data) {
    ElfInfo *info = alloc_elfinfo();
    int fd = -1;
    void *map = MAP_FAILED;
    struct stat st;

    if (!path) {
        info->error = strdup("Null path");
        return info;
    }

    fd = open(path, O_RDONLY);
    if (fd < 0) {
        info->error = strdup("Failed to open file");
        return info;
    }

    if (fstat(fd, &st) < 0) {
        info->error = strdup("Failed to stat file");
        goto cleanup;
    }

    if (st.st_size < 64) {
        info->error = strdup("File too small for ELF");
        goto cleanup;
    }

    map = mmap(NULL, st.st_size, PROT_READ, MAP_PRIVATE, fd, 0);
    if (map == MAP_FAILED) {
        info->error = strdup("Failed to mmap file");
        goto cleanup;
    }

    unsigned char *ehdr = (unsigned char *)map;

    if (st.st_size < 4 || memcmp(ehdr, ELFMAG, SELFMAG) != 0) {
        info->error = strdup("Not an ELF file");
        goto cleanup;
    }

    info->class_ = ehdr[EI_CLASS];
    info->data = ehdr[EI_DATA];

    if (info->class_ == ELF_CLASS_64) {
        Elf64_Ehdr *hdr = (Elf64_Ehdr *)map;
        info->type = hdr->e_type;
        info->machine = hdr->e_machine;

        Elf64_Phdr *phdr = (Elf64_Phdr *)((char *)map + hdr->e_phoff);
        for (int i = 0; i < hdr->e_phnum; i++) {
            if (phdr[i].p_type == PT_INTERP) {
                char *interp = (char *)map + phdr[i].p_vaddr;
                info->interpreter = strdup(interp);
                break;
            }
        }

        Elf64_Dyn *dyn = NULL;
        const char *strtab = NULL;
        size_t strtab_size = 0;

        for (int i = 0; i < hdr->e_phnum; i++) {
            if (phdr[i].p_type == PT_DYNAMIC) {
                dyn = (Elf64_Dyn *)((char *)map + phdr[i].p_vaddr);
                break;
            }
        }

        if (dyn) {
            for (Elf64_Dyn *d = dyn; d->d_tag != DT_NULL; d++) {
                switch (d->d_tag) {
                    case DT_STRTAB:
                        strtab = (const char *)((char *)map + d->d_un.d_ptr);
                        break;
                    case DT_STRSZ:
                        strtab_size = d->d_un.d_val;
                        break;
                    case DT_RPATH:
                        if (strtab) info->rpath = strdup(strtab + d->d_un.d_val);
                        break;
                    case DT_RUNPATH:
                        if (strtab) info->runpath = strdup(strtab + d->d_un.d_val);
                        break;
                    case DT_NEEDED:
                        if (strtab && info->needed_count < MAX_NEEDED) {
                            const char *name = strtab + d->d_un.d_val;
                            info->needed[info->needed_count].name = strdup(name);
                            info->needed[info->needed_count].found = 0;
                            info->needed[info->needed_count].path = NULL;
                            if (check_cb) check_cb(name, 0, user_data);
                            info->needed_count++;
                        }
                        break;
                }
            }
        }
    } else if (info->class_ == ELF_CLASS_32) {
        Elf32_Ehdr *hdr = (Elf32_Ehdr *)map;
        info->type = hdr->e_type;
        info->machine = hdr->e_machine;

        Elf32_Phdr *phdr = (Elf32_Phdr *)((char *)map + hdr->e_phoff);
        for (int i = 0; i < hdr->e_phnum; i++) {
            if (phdr[i].p_type == PT_INTERP) {
                char *interp = (char *)map + phdr[i].p_vaddr;
                info->interpreter = strdup(interp);
                break;
            }
        }

        Elf32_Dyn *dyn = NULL;
        const char *strtab = NULL;

        for (int i = 0; i < hdr->e_phnum; i++) {
            if (phdr[i].p_type == PT_DYNAMIC) {
                dyn = (Elf32_Dyn *)((char *)map + phdr[i].p_voffset);
                break;
            }
        }

        if (dyn) {
            for (Elf32_Dyn *d = dyn; d->d_tag != DT_NULL; d++) {
                switch (d->d_tag) {
                    case DT_STRTAB:
                        strtab = (const char *)((char *)map + d->d_un.d_val);
                        break;
                    case DT_STRSZ:
                        break;
                    case DT_RPATH:
                        if (strtab) info->rpath = strdup(strtab + d->d_un.d_val);
                        break;
                    case DT_RUNPATH:
                        if (strtab) info->runpath = strdup(strtab + d->d_un.d_val);
                        break;
                    case DT_NEEDED:
                        if (strtab && info->needed_count < MAX_NEEDED) {
                            const char *name = strtab + d->d_un.d_val;
                            info->needed[info->needed_count].name = strdup(name);
                            info->needed[info->needed_count].found = 0;
                            info->needed[info->needed_count].path = NULL;
                            if (check_cb) check_cb(name, 0, user_data);
                            info->needed_count++;
                        }
                        break;
                }
            }
        }
    } else {
        info->error = strdup("Unsupported ELF class");
        goto cleanup;
    }

    info->libc = detect_libc_from_interpreter(info->interpreter);
    if (info->libc == LIBC_UNKNOWN) {
        info->libc = detect_libc_from_needed(info->needed, info->needed_count);
    }

    if (check_cb) {
        for (size_t i = 0; i < info->needed_count; i++) {
            check_cb(info->needed[i].name, info->needed[i].found, user_data);
        }
    }

    if (info->machine != ELF_MACHINE_AARCH64 && info->machine != ELF_MACHINE_ARM) {
        info->compatible = 0;
        info->error = strdup("Unsupported architecture (only ARM/AARCH64 supported)");
    } else if (info->type != ELF_TYPE_EXEC && info->type != ELF_TYPE_DYN) {
        info->compatible = 0;
        info->error = strdup("Not an executable or shared library");
    } else {
        info->compatible = 1;
    }

cleanup:
    if (map != MAP_FAILED) munmap(map, st.st_size);
    if (fd >= 0) close(fd);
    return info;
}

void elfdetect_free(ElfInfo *info) {
    free_elfinfo(info);
}