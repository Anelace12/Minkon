#!/usr/bin/env bash
# Run the two-entry fixture with the APK's own Kotlin classes and libarchive JNI.
set -euo pipefail
serial=${1:?Pass an isolated ARM64 emulator serial and an ARM64 debug APK}
apk=${2:?Pass an ARM64 debug APK}
device() { adb -s "$serial" "$@"; }
[[ "$serial" == emulator-* && "$(device shell getprop ro.kernel.qemu)" == 1 ]]
[[ "$(device shell getprop ro.product.cpu.abi)" == arm64-v8a ]]
[[ "$(aapt dump badging "$apk" | sed -n "1p")" == "package: name='app.minkon.reader.debug'"* ]]
work=$(mktemp -d)
remote=$(device shell 'mktemp -d /data/local/tmp/minkon-archive.XXXXXX')
[[ "$remote" =~ ^/data/local/tmp/minkon-archive\.[[:alnum:]]{6}$ ]]
cleanup() {
    device shell "rm -f $remote/test.jar $remote/libarchive-jni.so $remote/debug.apk; rmdir $remote"
    rm -f "$work"/ArchiveReadCheck*.class "$work/test.jar" "$work/libarchive-jni.so"
    rmdir "$work"
}
trap cleanup EXIT
lib="$ANDROID_HOME/platforms/android-36/android.jar"
javac --release 17 -cp "$lib:core/common/build/intermediates/runtime_library_classes_jar/debug/bundleLibRuntimeToJarDebug/classes.jar" \
    -d "$work" tools/qa/ArchiveReadCheck.java
d8 --min-api 26 --lib "$lib" --output "$work/test.jar" "$work"/ArchiveReadCheck*.class
unzip -p "$apk" lib/arm64-v8a/libarchive-jni.so >"$work/libarchive-jni.so"
device push "$work/test.jar" "$work/libarchive-jni.so" "$remote/"
device push "$apk" "$remote/debug.apk"
device shell "cd $remote && chmod 444 test.jar debug.apk && LD_LIBRARY_PATH=$remote CLASSPATH=$remote/test.jar:$remote/debug.apk app_process /system/bin ArchiveReadCheck"
