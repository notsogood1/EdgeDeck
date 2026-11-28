// Hand-written equivalent of the aconfig-generated header for
// "android.content.res.flags-aconfig-cc-host-ro" (read-only flags).
// Values taken from AOSP platform/build/release @ android-17.0.0_r1,
// release config cp1a (the Android 17 r1 release):
//   resource_readwrite_flags : ENABLED  (aconfig/cp1a/android.content.res/...)
//   xml_file_size_limit      : DISABLED (only enabled from cp2a onwards)
// Only the flags referenced by libandroidfw/aapt2 are provided.
#pragma once
#ifdef __cplusplus
extern "C" {
#endif
static inline bool android_content_res_resource_readwrite_flags(void) { return true; }
static inline bool android_content_res_xml_file_size_limit(void) { return false; }
#ifdef __cplusplus
}
#endif
