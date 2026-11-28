# Native linux-arm64 build of AOSP aapt2 (android-17.0.0_r1) for use as
# android.aapt2FromMavenOverride with AGP. Source lists follow the AOSP
# Android.bp files at that tag; structure informed by
# github.com/lzhiyong/android-sdk-tools (Apache-2.0). No prebuilt binaries used.
cmake_minimum_required(VERSION 3.25)
project(aapt2_arm64 C CXX ASM)
set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_EXTENSIONS ON)          # gnu++2b, as in aapt2_defaults
set(CMAKE_C_STANDARD 11)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)
endif()
set(SRC ${CMAKE_SOURCE_DIR}/src)
add_compile_definitions(_FILE_OFFSET_BITS=64)
add_compile_options(-w)               # third-party warnings are not actionable here

# ---- abseil + protobuf (AOSP external/, protobuf 33.5) ----
set(ABSL_PROPAGATE_CXX_STD ON CACHE BOOL "" FORCE)
set(ABSL_BUILD_TESTING OFF CACHE BOOL "" FORCE)
add_subdirectory(${SRC}/abseil-cpp EXCLUDE_FROM_ALL)
set(protobuf_ABSL_PROVIDER package CACHE STRING "" FORCE)
set(protobuf_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(protobuf_BUILD_CONFORMANCE OFF CACHE BOOL "" FORCE)
set(protobuf_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(protobuf_BUILD_LIBUPB ON CACHE BOOL "" FORCE)   # protoc links the upb generators
set(protobuf_BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(protobuf_INSTALL OFF CACHE BOOL "" FORCE)
set(protobuf_WITH_ZLIB OFF CACHE BOOL "" FORCE)
set(absl_FOUND TRUE)
add_subdirectory(${SRC}/protobuf EXCLUDE_FROM_ALL)

# ---- fmt ----
add_subdirectory(${SRC}/fmtlib EXCLUDE_FROM_ALL)

# ---- system zlib / expat ----
find_package(ZLIB REQUIRED)
find_package(EXPAT REQUIRED)

# ---- libpng (AOSP external/libpng, prebuilt pnglibconf.h in tree) ----
file(GLOB PNG_SRCS ${SRC}/libpng/png*.c)
list(REMOVE_ITEM PNG_SRCS ${SRC}/libpng/pngtest.c)
add_library(png_static STATIC ${PNG_SRCS}
  ${SRC}/libpng/arm/arm_init.c
  ${SRC}/libpng/arm/filter_neon_intrinsics.c
  ${SRC}/libpng/arm/palette_neon_intrinsics.c)
target_include_directories(png_static PUBLIC ${SRC}/libpng)
target_compile_options(png_static PRIVATE -O3)
target_link_libraries(png_static PUBLIC ZLIB::ZLIB)

set(COMMON_INC
  ${SRC}/libbase/include ${SRC}/logging/liblog/include ${SRC}/core/include
  ${SRC}/core/libcutils/include ${SRC}/core/libutils/include ${SRC}/core/libutils/binder/include
  ${SRC}/core/libsystem/include ${SRC}/libziparchive/include
  ${SRC}/incremental_delivery/incfs/util/include ${SRC}/incremental_delivery/incfs/kernel-headers
  ${SRC}/native/include ${SRC}/fmtlib/include ${SRC}/googletest/googletest/include)

# AOSP code is written for clang/libc++; two gcc/libstdc++ shims:
#  - clang nullability qualifiers (_Nonnull/_Nullable) are not gcc keywords
#  - several androidfw files rely on libc++ including <cstring> transitively
set(AOSP_GCC_SHIMS "_Nonnull=" "_Nullable=" "_Null_unspecified=")

# ---- libbase ----
set(_s chrono_utils cmsg file hex logging mapped_file parsebool parsenetaddress
  posix_strerror_r process properties result stringprintf strings threads test_utils errors_unix)
list(TRANSFORM _s REPLACE "(.+)" "${SRC}/libbase/\\1.cpp")
add_library(libbase STATIC ${_s})
target_include_directories(libbase PUBLIC ${COMMON_INC})
target_link_libraries(libbase PUBLIC fmt::fmt)

# ---- liblog ----
set(_s log_event_list log_event_write logger_name logger_read logger_write properties
  logprint event_tag_map log_time pmsg_reader pmsg_writer logd_reader logd_writer)
list(TRANSFORM _s REPLACE "(.+)" "${SRC}/logging/liblog/\\1.cpp")
add_library(liblog STATIC ${_s})
target_compile_definitions(liblog PRIVATE LIBLOG_LOG_TAG=1006 _XOPEN_SOURCE=700
  FAKE_LOG_DEVICE=1 SNET_EVENT_LOG_TAG=1397638686 ANDROID_DEBUGGABLE=0)
target_include_directories(liblog PUBLIC ${COMMON_INC})

# ---- libcutils (host subset) ----
set(_s canned_fs_config config_utils fs fs_config hashmap iosched_policy load_file multiuser
  native_handle properties record_stream socket_inaddr_any_server_unix socket_local_client_unix
  socket_local_server_unix socket_network_client_unix sockets_unix sockets str_parms
  ashmem-host trace-host)
list(TRANSFORM _s REPLACE "(.+)" "${SRC}/core/libcutils/\\1.cpp")
add_library(libcutils STATIC ${_s} ${SRC}/core/libcutils/strlcpy.c)
target_compile_definitions(libcutils PRIVATE _GNU_SOURCE)
target_include_directories(libcutils PUBLIC ${COMMON_INC})

# ---- libutils ----
set(_s FileMap JenkinsHash LightRefBase NativeHandle Printer StopWatch SystemClock Threads
  Timers Tokenizer misc Looper binder/Errors binder/RefBase binder/SharedBuffer binder/String16
  binder/String8 binder/StrongPointer binder/Unicode binder/VectorImpl)
list(TRANSFORM _s REPLACE "(.+)" "${SRC}/core/libutils/\\1.cpp")
add_library(libutils STATIC ${_s})
target_compile_definitions(libutils PRIVATE ${AOSP_GCC_SHIMS})
target_include_directories(libutils PUBLIC ${COMMON_INC})

# ---- libziparchive ----
add_library(libziparchive STATIC
  ${SRC}/libziparchive/zip_archive.cc ${SRC}/libziparchive/zip_archive_stream_entry.cc
  ${SRC}/libziparchive/zip_cd_entry_map.cc ${SRC}/libziparchive/zip_writer.cc
  ${SRC}/libziparchive/zip_error.cpp ${SRC}/libziparchive/incfs_support/signal_handling.cpp)
target_compile_definitions(libziparchive PRIVATE ZLIB_CONST ZIPARCHIVE_DISABLE_CALLBACK_API=1)
target_include_directories(libziparchive PUBLIC ${COMMON_INC} ${SRC}/libziparchive/incfs_support/include)
target_link_libraries(libziparchive PUBLIC ZLIB::ZLIB)

# ---- libincfs-utils (host: map_ptr only) + libbuildversion ----
add_library(libincfs_utils STATIC ${SRC}/incremental_delivery/incfs/util/map_ptr.cpp)
target_include_directories(libincfs_utils PUBLIC ${COMMON_INC})
add_library(libbuildversion STATIC ${SRC}/soong/cc/libbuildversion/libbuildversion.cpp)
target_include_directories(libbuildversion PUBLIC ${SRC}/soong/cc/libbuildversion/include)

# ---- libandroidfw (host) ----
set(_s ApkAssets ApkParsing Asset AssetDir AssetManager AssetManager2 AssetsProvider
  AttributeResolution BigBuffer BigBufferStream ChunkIterator ConfigDescription CursorWindow
  FileStream Idmap LoadedArsc Locale LocaleData LocaleDataLookup misc NinePatch ObbFile
  PosixUtils Png PngChunkFilter PngCrunch ResourceTimer ResourceTypes ResourceUtils
  StreamingZipInflater StringPool TypeWrappers Util ZipFileRO ZipUtils PathUtils)
list(TRANSFORM _s REPLACE "(.+)" "${SRC}/base/libs/androidfw/\\1.cpp")
add_library(libandroidfw STATIC ${_s})
target_compile_definitions(libandroidfw PRIVATE STATIC_ANDROIDFW_FOR_TOOLS _GNU_SOURCE NDEBUG ${AOSP_GCC_SHIMS})
target_compile_options(libandroidfw PRIVATE "SHELL:-include cstring")
target_include_directories(libandroidfw PUBLIC
  ${SRC}/base/libs/androidfw/include ${SRC}/base/libs/androidfw/include_pathutils
  ${CMAKE_SOURCE_DIR}/generated ${COMMON_INC} ${SRC}/native/libs/binder/include)
target_link_libraries(libandroidfw PUBLIC png_static libincfs_utils fmt::fmt)

# ---- aapt2 protos (lite runtime, like Android.bp proto.type=lite) ----
set(AAPT2 ${SRC}/base/tools/aapt2)
set(PROTO_OUT ${CMAKE_BINARY_DIR}/proto)
file(MAKE_DIRECTORY ${PROTO_OUT} ${CMAKE_BINARY_DIR}/protoroot/frameworks/base)
if(NOT EXISTS ${CMAKE_BINARY_DIR}/protoroot/frameworks/base/tools)
  file(CREATE_LINK ${SRC}/base/tools ${CMAKE_BINARY_DIR}/protoroot/frameworks/base/tools SYMBOLIC)
endif()
set(PROTO_SRCS)
foreach(p ApkInfo Configuration Resources ResourceMetadata ResourcesInternal)
  list(APPEND PROTO_SRCS ${PROTO_OUT}/frameworks/base/tools/aapt2/${p}.pb.cc)
  add_custom_command(
    OUTPUT ${PROTO_OUT}/frameworks/base/tools/aapt2/${p}.pb.cc ${PROTO_OUT}/frameworks/base/tools/aapt2/${p}.pb.h
    COMMAND $<TARGET_FILE:protoc> --proto_path=${CMAKE_BINARY_DIR}/protoroot
            --cpp_out=lite:${PROTO_OUT} frameworks/base/tools/aapt2/${p}.proto
    DEPENDS protoc ${AAPT2}/${p}.proto)
endforeach()

set(_s compile/IdAssigner compile/InlineXmlFormatParser compile/PseudolocaleGenerator
  compile/Pseudolocalizer compile/XmlIdCollector configuration/ConfigurationParser
  dump/DumpManifest filter/AbiFilter filter/ConfigFilter format/Archive format/Container
  format/binary/BinaryResourceParser format/binary/ResChunkPullParser format/binary/ResEntryWriter
  format/binary/TableFlattener format/binary/XmlFlattener format/proto/ProtoDeserialize
  format/proto/ProtoSerialize io/File io/FileSystem io/StringStream io/Util io/ZipArchive
  link/AutoVersioner link/FeatureFlagsFilter link/FlaggedXmlVersioner
  link/FlagNotEnabledResourceRemover link/ManifestFixer link/NoDefaultResourceRemover
  link/PrivateAttributeMover link/ReferenceLinker link/ResourceExcluder link/TableMerger
  link/XmlCompatVersioner link/XmlNamespaceRemover link/XmlReferenceLinker
  optimize/MultiApkGenerator optimize/ResourceDeduper optimize/ResourceFilter optimize/Obfuscator
  optimize/VersionCollapser process/ProductFilter process/SymbolTable split/TableSplitter
  text/Printer text/Unicode text/Utf8Iterator util/Files util/Util Debug DominatorTree
  java/AnnotationProcessor java/ClassDefinition java/JavaClassGenerator
  java/ManifestClassGenerator java/ProguardRules LoadedApk Resource ResourceParser
  ResourceTable ResourceUtils ResourceValues SdkConstants trace/TraceBuffer
  xml/XmlActionExecutor xml/XmlDom xml/XmlPullParser xml/XmlUtil ValueTransformer)
list(TRANSFORM _s REPLACE "(.+)" "${AAPT2}/\\1.cpp")
add_library(libaapt2 STATIC ${_s} ${PROTO_SRCS})
target_compile_options(libaapt2 PUBLIC -fno-exceptions -fno-rtti "SHELL:-include cstring" "SHELL:-include cstdint")
target_compile_definitions(libaapt2 PUBLIC ${AOSP_GCC_SHIMS})
target_include_directories(libaapt2 PUBLIC ${AAPT2} ${PROTO_OUT} ${PROTO_OUT}/frameworks/base/tools/aapt2
  ${SRC}/base/cmds/idmap2/libidmap2_policies/include ${EXPAT_INCLUDE_DIRS}
  ${SRC}/protobuf/third_party/utf8_range)
target_link_libraries(libaapt2 PUBLIC libandroidfw libutils libcutils libziparchive libbase
  liblog libbuildversion protobuf::libprotobuf-lite EXPAT::EXPAT png_static ZLIB::ZLIB)

set(_s ApkInfo Command Compile Convert Diff Dump Link Optimize Util)
list(TRANSFORM _s REPLACE "(.+)" "${AAPT2}/cmd/\\1.cpp")
add_executable(aapt2 ${AAPT2}/Main.cpp ${_s})
target_link_libraries(aapt2 PRIVATE libaapt2 -static-libstdc++ -static-libgcc)
