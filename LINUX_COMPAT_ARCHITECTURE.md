# Linux Compatibility Layer - Technical Architecture

## Overview

This document describes the architecture for a Linux Compatibility Layer that enables VS Code Mobile to execute Linux ARM64 (glibc) binaries directly on Android, with automatic runtime selection and fallback to PRoot.

---

## Current Architecture Analysis

### Execution Environment
- **Host**: Android (bionic libc), targetSdk=28 (allows exec from app data dir)
- **code-server**: Node.js (bundled Android Node, bionic) running VS Code workbench
- **Extension Host**: Forked Node.js process from code-server
- **Terminal**: node-pty (native module, uses forkpty) → spawns `/system/bin/sh`
- **Current glibc execution**: PRoot Ubuntu container via `ubuntu` launcher script

### Extension Host Process Execution Flow
```
Extension (JS) → child_process.spawn() → Node.js libuv → fork/exec → Binary
```

The extension host runs in the same process tree as code-server, so any child process spawned inherits:
- Environment variables (PATH, LD_LIBRARY_PATH, HOME, etc.)
- File descriptors
- Working directory
- Process group

### Key Integration Points
1. **Node.js child_process.spawn** - Primary execution path for extensions
2. **node-pty** - Terminal PTY creation (separate native module)
3. **Tasks/Terminals** - VS Code tasks.json / terminal profiles
4. **Language Servers** - Started by extensions via spawn

---

## Proposed Architecture

### 1. ELF Detector (Stage 1)
**Location**: `native/elfdetect/` + Java wrapper

**Responsibilities**:
- Parse ELF header (identify architecture, type, endianness)
- Read program headers (identify interpreter / dynamic linker)
- Parse dynamic section (NEEDED libraries, RPATH/RUNPATH)
- Detect libc dependency (glibc vs bionic vs musl)
- Check library availability on system
- Return structured compatibility report

**Output**: JSON with:
```json
{
  "arch": "aarch64",
  "type": "EXEC",
  "interpreter": "/lib/ld-linux-aarch64.so.1",
  "libc": "glibc",
  "needed": ["libc.so.6", "libstdc++.so.6", "libm.so.6"],
  "rpath": [],
  "runpath": [],
  "compatible": false,
  "missing": ["libc.so.6", "libstdc++.so.6"],
  "recommendedRuntime": "glibc"
}
```

### 2. Runtime Interface (Common)
**Interface**: `Runtime` (Java) + native implementations

```java
interface Runtime {
    String getId();                    // "android-native", "glibc", "proot-ubuntu"
    String getName();                  // Human readable
    boolean supports(ElfInfo info);    // Can this runtime execute this binary?
    Process execute(ExecRequest req);  // Execute with full stdio handling
    void prepare();                    // Initialize runtime (extract libs, etc.)
    boolean isAvailable();             // Runtime ready?
    RuntimeInfo getInfo();             // Version, paths, status
}
```

### 3. Android Native Runtime (Stage 2)
**Execution**: Direct execve on bionic
**Use case**: Binaries linked against bionic (Termux, Android NDK builds)
**Implementation**: Standard `ProcessBuilder` with proper environment
**Environment setup**: 
- `LD_LIBRARY_PATH` → app's nativeLibraryDir + Termux prefix
- `PATH` → /system/bin + app bin dirs
- `HOME` → filesDir

### 4. Linux ARM64 Runtime - glibc (Stage 3) ⭐ CORE
**Challenge**: Execute glibc binaries on bionic kernel without full container

**Approach**: **glibc compatibility layer via LD_PRELOAD + custom linker**

#### Components:
1. **Bundled glibc** - Minimal glibc (libc.so.6, libm.so.6, libdl.so.2, libpthread.so.0, librt.so.1, libstdc++.so.6, libgcc_s.so.1)
2. **Custom dynamic linker** - Modified `ld-linux-aarch64.so.1` that:
   - Redirects library search to our bundled glibc dir
   - Handles bionic kernel syscalls correctly
3. **LD_PRELOAD shim** - Intercepts problematic syscalls (like Termux's termuxpath.c)
4. **Library resolver** - Maps Linux paths to Android equivalents

#### Implementation Options:
**Option A: gcompat (Alpine's glibc compatibility layer)**
- Lightweight (~200KB)
- Designed for musl→glibc, but adaptable
- Requires patching for bionic kernel

**Option B: Custom linker + bundled glibc (Recommended)**
- Bundle glibc 2.38+ compiled for Android (bionic kernel, glibc userspace)
- Use `bionic` syscalls directly where possible
- LD_PRELOAD shim for path translation and missing syscalls
- Similar to how Termux works but for glibc binaries

**Option C: Box64/FEX (x86_64 emulation)** - Not applicable (we're ARM64→ARM64)

#### Selected Approach: Bundled glibc + Custom Linker + LD_PRELOAD
1. Compile glibc for `aarch64-linux-android` (bionic kernel, glibc userspace) using NDK
2. Create custom `ld-linux-aarch64.so.1` that searches our lib dir first
3. LD_PRELOAD shim (`libglibc_compat.so`) that:
   - Translates `/lib` → our glibc dir
   - Translates `/usr/lib` → our glibc dir  
   - Handles `AT_SECURE` for setuid
   - Implements missing syscalls (timerfd, eventfd, etc.) via bionic equivalents
4. Environment: `LD_LIBRARY_PATH=/data/user/0/com.vscode.android/files/glibc/lib`

#### glibc Build:
```bash
# Using NDK to build glibc for Android
NDK=/path/to/ndk
TARGET=aarch64-linux-android
# Build minimal glibc (no locale, no nss, static nss)
```

### 5. PRoot Fallback Runtime (Stage 5)
**Execution**: PRoot with Ubuntu rootfs
**Use case**: Binaries requiring:
- Specific kernel interfaces (/proc, /sys)
- Systemd, dbus
- Complex library dependencies
- setuid binaries

**Integration**: Existing `ubuntu` launcher script, enhanced with:
- On-demand rootfs download/extract
- Shared rootfs across runtimes
- Better error reporting

### 6. Runtime Manager (Java)
**Location**: `LinuxCompatManager.java`

**Responsibilities**:
- Register and manage runtimes
- Select best runtime for a binary (using ELF detector)
- Handle runtime installation/updates
- Cache detection results
- Provide API for extension host integration

### 7. Extension Host Integration (Stage 4) ⭐ CRITICAL
**Challenge**: Intercept `child_process.spawn` in Node.js extension host

**Approach**: **Node.js --require hook** injected at extension host startup

#### Implementation:
1. Create `linux-compat-hook.js` that:
   - Wraps `child_process.spawn` / `spawnSync` / `execFile`
   - Sends binary path to Java side via IPC (stdin/stdout or socket)
   - Java side runs ELF detector, selects runtime
   - Java side executes via appropriate runtime
   - Returns stdio streams to Node.js

2. Inject via `VscodeRuntime.java`:
   ```java
   // Add to Node.js args for extension host
   "--require", "/data/user/0/com.vscode.android/files/linux-compat-hook.js"
   ```

3. Communication protocol (JSON over stdin/stdout):
   ```json
   // Request from Node.js
   {"type": "execute", "cmd": ["/path/to/binary", "arg1"], "env": {...}, "cwd": "/path"}
   
   // Response from Java
   {"type": "result", "pid": 1234, "stdin": "pipe://...", "stdout": "pipe://...", "stderr": "pipe://..."}
   ```

**Alternative simpler approach**: Replace `child_process.spawn` globally in extension host to call a Java wrapper via JNI or a local HTTP endpoint.

**Best approach**: Use existing `SafBridge` pattern - a local Unix domain socket or named pipe between Node.js and Java service.

### 8. Terminal Integration
For `node-pty` terminals:
- Detect shell binary via ELF detector
- If glibc shell (bash from Ubuntu), route PTY creation through glibc runtime
- Modify `TerminalProfilesPatch.java` to use compatibility layer

### 9. UI - Linux Compatibility Layer Page (Stage 6)
**Location**: New WebView page in VS Code workbench

**Features**:
- Device architecture info
- Runtime status (installed, version, health)
- Library inventory
- Active processes
- Actions: Install/Update/Repair/Remove runtimes
- Compatibility test tool

---

## File Structure

```
android-app/app/src/main/
├── java/com/vscode/android/
│   ├── linuxcompat/
│   │   ├── LinuxCompatManager.java      # Main manager
│   │   ├── ElfDetector.java             # Java wrapper for native detector
│   │   ├── ElfInfo.java                 # Data class for ELF info
│   │   ├── Runtime.java                 # Interface
│   │   ├── AndroidNativeRuntime.java
│   │   ├── GlibcRuntime.java
│   │   ├── ProotRuntime.java
│   │   ├── ExecRequest.java
│   │   ├── ExecResult.java
│   │   ├── RuntimeInfo.java
│   │   └── LinuxCompatService.java      # Background service for IPC
│   ├── VscodeRuntime.java               # Modified: inject hook
│   └── TerminalProfilesPatch.java       # Modified: use compat layer
├── native/
│   ├── elfdetect/
│   │   ├── elfdetect.c                  # Native ELF parser
│   │   ├── elfdetect.h
│   │   └── CMakeLists.txt
│   ├── glibc_compat/
│   │   ├── glibc_compat.c               # LD_PRELOAD shim
│   │   ├── linker_patch.c               # Custom linker patches
│   │   └── CMakeLists.txt
│   └── termuxpath.c                     # Existing (reference)
├── assets/
│   ├── linux-compat-hook.js             # Node.js hook for extension host
│   └── glibc/                           # Bundled glibc (populated at build)
│       ├── lib/
│       │   ├── libc.so.6
│       │   ├── libm.so.6
│       │   ├── libdl.so.2
│       │   ├── libpthread.so.0
│       │   ├── librt.so.1
│       │   ├── libstdc++.so.6
│       │   └── libgcc_s.so.1
│       └── lib64/ -> lib
```

---

## Build Integration

### Gradle Changes
- Add NDK build for `elfdetect` and `glibc_compat` native libs
- Bundle glibc libraries in APK assets
- Copy native libs to `jniLibs/arm64-v8a/`

### GitHub Actions
- Build glibc for Android (aarch64-linux-android) as separate job
- Extract required libraries
- Include in APK build

---

## Security Considerations

1. **No root required** - All operations in app sandbox
2. **Process isolation** - Each runtime executes in separate process
3. **Path validation** - Only allow execution from approved directories
4. **Signature verification** - Verify bundled glibc integrity
5. **User consent** - Prompt before installing new runtimes
6. **SELinux compliance** - Use only allowed exec paths (nativeLibraryDir)

---

## Testing Strategy

1. **Unit tests**: ELF detector with various binaries
2. **Integration tests**: Execute test binaries (glibc hello world, OpenCode CLI, etc.)
3. **Extension tests**: Verify language servers, terminals work
4. **Performance tests**: Measure startup time, memory usage
5. **Compatibility matrix**: Test across Android versions (API 24-35)

---

## Migration Path

1. **Phase 1**: ELF detector + Android Native Runtime (no breaking changes)
2. **Phase 2**: Glibc runtime + hook injection (opt-in via setting)
3. **Phase 3**: PRoot fallback + runtime manager
4. **Phase 4**: UI + automatic runtime selection
5. **Phase 5**: Deprecate manual `ubuntu` wrappers

---

## References

- Termux: `termuxpath.c` path rewriting via LD_PRELOAD
- gcompat: Alpine's glibc compatibility layer
- bionic libc: Android's C library (differs from glibc)
- PRoot: User-space chroot implementation
- code-server extension host: Node.js forked process
- node-pty: Native PTY module for terminals