"""Build the ARM64 JNI entry point from the bundled exteraGram prefab archives."""
import os
import pathlib
import subprocess
import tempfile
import zipfile
root = pathlib.Path(__file__).resolve().parents[1]
sdk = pathlib.Path(os.environ.get("ANDROID_HOME", pathlib.Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk"))
compiler = sdk / "ndk/27.3.13750724/toolchains/llvm/prebuilt/windows-x86_64/bin/clang++.exe"
out = root / "TMessagesProj/src/main/jniLibs/arm64-v8a/libexterahook.so"
out.parent.mkdir(exist_ok=True, parents=True)
with tempfile.TemporaryDirectory() as temp:
    tmp = pathlib.Path(temp)
    for aar in (root / "gradle/local-maven/com").rglob("*.aar"):
        with zipfile.ZipFile(aar) as z:
            for name in z.namelist():
                if name.endswith("/exterahook.h") or ("arm64" in name and name.endswith((".a", "/libshadowhook.so", "/libc++_shared.so"))):
                    (tmp / pathlib.Path(name).name).write_bytes(z.read(name))
    (tmp / "bridge.cpp").write_text("""
#include <jni.h>
#include "exterahook.h"
extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) { return ExteraHookJniOnLoad(vm); }
extern "C" JNIEXPORT void JNICALL JNI_OnUnload(JavaVM* vm, void*) { ExteraHookJniOnUnload(vm); }
""")
    linker = next(pathlib.Path.home().glob(".rustup/toolchains/stable-*/lib/rustlib/*/bin/gcc-ld/ld.lld.exe"))
    subprocess.run([compiler, "--ld-path="+str(linker), "--target=aarch64-linux-android24", "-shared", "-fPIC", "-Wl,-z,max-page-size=16384",
                    "-Wl,-soname,libexterahook.so", "-Wl,--no-undefined", "bridge.cpp", "-L.", "-lexterahook",
                    "-llsplant", "-ldex_builder_static", "-lshadowhook", "-llog", "-ldl", "-landroid",
                    "-lz", "-o", out], cwd=tmp, check=True)

