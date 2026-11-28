# aapt2 on ARM64

[← Back to README](../README.md)

Why and how EdgeDeck builds aapt2 natively for its linux-arm64 build host (Raspberry Pi 4). Only needed on ARM64
Linux; x86-64 hosts use the stock aapt2 from Google Maven.

| | |
| :--- | :--- |
| **Binary** | aapt2 2.20, from AOSP `android-17.0.0_r1` |
| **Used by** | AGP 9.5.3, via `android.aapt2FromMavenOverride` |
| **Installed at** | `~/edgedeck/toolchain/bin/aapt2` (not committed) |
| **Build time** | About 1.5–2 h on a Raspberry Pi 4 at `-j3` |

---

## Problem
AGP 9.5.3 downloads aapt2 from Google Maven (`com.android.tools.build:aapt2:9.5.3-16666295:linux`).
That binary is **x86-64 only** (`ELF 64-bit LSB pie executable, x86-64`). Google publishes no
linux-arm64 aapt2, and the SDK `build-tools` packages are x86-64 too.

---

## Options rejected
| Option | Why not |
| :--- | :--- |
| Run Google's x86-64 aapt2 under qemu-user | Needs an x86-64 glibc sysroot; slow and fragile in AGP's daemon mode. Not a real fix. |
| `~/android-sdk/aapt2` already on the machine | Static arm64 aapt2 2.19 built under Termux (`/data/data/com.termux/...` paths in the binary); origin unverifiable. Not used. |
| Debian `aapt` package (`1:14~beta1-3`) | Android 14 beta 1 era; too old for AGP 9.5 / android-37 resource tables. |

---

## What was built
aapt2 **2.20** compiled natively from AOSP source at platform tag **`android-17.0.0_r1`**
(the newest platform tag; frameworks/base has no platform-tools-36+ tags). No prebuilt binaries.

| Dir | AOSP repo | Commit |
| :--- | :--- | :--- |
| abseil-cpp | platform/external/abseil-cpp | `474258796bcf112de75a1f89d022ba80b6d0b746` |
| base (sparse: tools/aapt2, libs/androidfw, cmds/idmap2/libidmap2_policies, include) | platform/frameworks/base | `94b4c163b7dfe5ce3607f7bb8456f9573f7de57d` |
| core | platform/system/core | `545d2487e38192a2ce25040897ced877cf6b4f53` |
| fmtlib | platform/external/fmtlib | `e3bef0ad2e9d4ea38ba3b4b2b59e0514f7025fed` |
| googletest (headers) | platform/external/googletest | `9bcfc87429e9a9e02ccf2b8424b748f05c4842a5` |
| incremental_delivery | platform/system/incremental_delivery | `6b853f9e5703a8c90648f82850a3a01d9763e619` |
| libbase | platform/system/libbase | `fef4173e19d97cd4b4fc09a06bccbf800d0d3937` |
| libpng | platform/external/libpng | `f3997b4b299d808f122ab1d999556d57abf5540d` |
| libziparchive | platform/system/libziparchive | `bdd41f9c99400f241363b035eb64ad3d5f063c82` |
| logging | platform/system/logging | `d35ba620451b28512f46ebb5421f783fd77968d5` |
| native | platform/frameworks/native | `ae266dcb706d083868578cfedce381ef44488a07` |
| protobuf (33.5) | platform/external/protobuf | `db06feae31e2a10ffc7ddaccd9e285ff7c13c0ab` |
| soong (libbuildversion) | platform/build/soong | `6722dd8833db7482df1a2543ca3fcf67ddf0f7b1` |
| release-cfg (flag values only) | platform/build/release | `c85f4aebe46714235599a9bd6430a0fe30c6e8d5` |

Toolchain: gcc/g++ 14.2.0 (Debian 13), Ninja 1.12.1, Kitware CMake 4.5.1
(`cmake-4.5.1-linux-aarch64.tar.gz`, sha256 `3bec208f…e70d536`, verified against Kitware's SHA-256 file).
System zlib 1.3.1 and expat 2.9.0 are linked dynamically.

The build files (`toolchain/aapt2-build/CMakeLists.txt`) are EdgeDeck's own; source lists follow
the AOSP `Android.bp` files at the tag; structure informed by github.com/lzhiyong/android-sdk-tools (Apache-2.0).
Host-only scope: libincfs is reduced to `util/map_ptr.cpp` (AOSP `libincfs-utils`), so boringssl,
selinux and pcre are not needed.

### aconfig flags
aapt2/androidfw use the generated `android.content.res.flags-aconfig-cc-host-ro` library. It is replaced
by `generated/android_content_res.h` with the read-only values of release config `cp1a`
(platform/build/release @ android-17.0.0_r1): `resource_readwrite_flags = true`
(`aconfig/cp1a/...`), `xml_file_size_limit = false` (enabled only from `cp2a`).

### Changes needed for gcc/libstdc++ (AOSP builds with clang/libc++)
1. `-include cstring` / `-include cstdint` (CMake `SHELL:` form) for androidfw and aapt2 sources that relied on libc++ transitive includes.
2. `_Nonnull=`, `_Nullable=`, `_Null_unspecified=` defines (clang nullability qualifiers) for libutils/androidfw/aapt2.
3. `patches/0001-map_ptr-operator-decrement-for-libstdcxx.patch`: adds `operator--` to `incfs::map_ptr::const_iterator` (it claims random access; libstdc++'s `std::advance` instantiates `--`).
4. `protobuf_BUILD_LIBUPB=ON` (protoc links the upb generators) and protobuf's `third_party/utf8_range` include dir for the generated `.pb.cc` files.
Protos are compiled with `--cpp_out=lite:` (as in Android.bp `proto.type: "lite"`).

---

## Reproduce
```bash
cd ~/edgedeck/toolchain/aapt2-build
./fetch_sources.sh                    # AOSP repos @ android-17.0.0_r1 (blobless sparse clones)
git -C src/incremental_delivery apply ../../patches/0001-map_ptr-operator-decrement-for-libstdcxx.patch  # if not applied
./build_aapt2.sh 3                    # cmake -G Ninja ... ; ninja aapt2 ; install + strip to ~/edgedeck/toolchain/bin
bash smoketest/run.sh ~/edgedeck/toolchain/bin/aapt2
```
Full build on a Raspberry Pi 4 (4 cores, 4 GB): roughly 1.5–2 h at `-j3`.

---

## Verification (smoketest/run.sh, see smoketest.log)
- `aapt2 version` → `Android Asset Packaging Tool (aapt) 2.20-SOONG BUILD NUMBER PLACEHOLDER`
- `compile` + `link` against `platforms/android-37.0/android.jar` (binary and `--proto-format`) succeed;
  `dump badging` reports `compileSdkVersion='37'`; `dump resources`, `dump xmltree` work; `R.java` generated.
- Daemon mode (`aapt2 m`, used by AGP) prints `Ready`, compiles, `Done`, `Exiting daemon`.
- AGP 9.5.3 uses it for the full EdgeDeck debug build (resource compile/link tasks pass).

Installed binary: `~/edgedeck/toolchain/bin/aapt2` (stripped),
sha256 `d49cd9f1869bbede8f3f45fc0825ef61e1f0aea548e4cba9656d7d49b7620e3f`.
`ldd`: libexpat.so.1, libz.so.1, libm.so.6, libc.so.6.

---

## Gradle wiring
Machine-specific, in `~/.gradle/gradle.properties` (not committed in the project):
```
android.aapt2FromMavenOverride=$HOME/edgedeck/toolchain/bin/aapt2
org.gradle.java.home=/usr/lib/jvm/java-21-openjdk-arm64
```
(JDK 25 on this machine is a JRE without `javac`; JDK 21 is the full JDK.)

---

## Limitations
- Version string lacks a Soong build number; not byte-identical to Google's aapt2 build (different compiler/stdlib).
- Dynamically linked against the host glibc, zlib and expat; intended for this host, not for redistribution.
- aapt2 2.20 (android-17.0.0_r1) vs the Maven aapt2 AGP 9.5.3 expects (studio branch build 16666295): no incompatibility observed in this build.

[← Back to README](../README.md)
