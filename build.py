#!/usr/bin/env python3
"""Build Repak.apk without Gradle: aapt2 + javac + d8 + apksigner.

Environment overrides:
  BUILD_TOOLS   Android build-tools dir (aapt2/d8/zipalign/apksigner)
  ANDROID_JAR   platform android.jar
  JAVA_HOME     JDK 17 home
  KEYSTORE      signing keystore (generated locally if missing)
  KEYSTORE_PASS keystore password
  KEY_ALIAS     key alias inside the keystore
  OUT_APK       output APK path
"""
import os, shutil, subprocess, sys

BASE = os.path.dirname(os.path.abspath(__file__))
HOME = os.path.expanduser("~")


def first_existing(*paths):
    for path in paths:
        if path and os.path.exists(path):
            return path
    return None


def find_build_tools():
    android_home = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    candidates = [os.environ.get("BUILD_TOOLS"),
                  os.path.join(HOME, "workspace/apk-clone/tools/android-15")]
    if android_home:
        bt_root = os.path.join(android_home, "build-tools")
        if os.path.isdir(bt_root):
            for name in sorted(os.listdir(bt_root), reverse=True):
                candidates.append(os.path.join(bt_root, name))
    return first_existing(*candidates)


def find_android_jar():
    android_home = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    candidates = [os.environ.get("ANDROID_JAR"),
                  os.path.join(HOME, "workspace/webview-apks/tools/android.jar")]
    if android_home:
        platforms = os.path.join(android_home, "platforms")
        if os.path.isdir(platforms):
            for name in sorted(os.listdir(platforms), reverse=True):
                candidates.append(os.path.join(platforms, name, "android.jar"))
    return first_existing(*candidates)


def find_jdk():
    javac = shutil.which("javac")
    return first_existing(
        os.environ.get("JAVA_HOME"),
        os.path.join(HOME, "workspace/webview-apks/tools/jdk"),
        os.path.dirname(os.path.dirname(javac)) if javac else None,
    )


BT = find_build_tools()
JDK = find_jdk()
ANDROID_JAR = find_android_jar()
LEGACY_KEYSTORE = os.path.join(HOME, "workspace/webview-apks/webview.keystore")
KEYSTORE = os.environ.get("KEYSTORE") or first_existing(LEGACY_KEYSTORE) \
    or os.path.join(BASE, "repak.keystore")
KS_PASS = os.environ.get("KEYSTORE_PASS") or (
    None if KEYSTORE == LEGACY_KEYSTORE else "repak")
KEY_ALIAS = os.environ.get("KEY_ALIAS") or (
    "webview" if KEYSTORE == LEGACY_KEYSTORE else "repak")
OUT = os.environ.get("OUT_APK") or (
    os.path.join(HOME, "workspace/your_files/Repak.apk")
    if os.path.isdir(os.path.join(HOME, "workspace/your_files"))
    else os.path.join(BASE, "Repak.apk"))

VERSION_CODE = os.environ.get("VERSION_CODE", "4")
VERSION_NAME = os.environ.get("VERSION_NAME", "2.2")

env = dict(os.environ)
if JDK:
    env["JAVA_HOME"] = JDK
    env["PATH"] = os.path.join(JDK, "bin") + ":" + env["PATH"]
if BT:
    env["PATH"] = BT + ":" + env["PATH"]


def run(cmd):
    print("+", " ".join(cmd))
    subprocess.run(cmd, check=True, env=env)


def ensure_keystore():
    if os.path.exists(KEYSTORE):
        return
    print("Generating local signing keystore:", KEYSTORE)
    run([os.path.join(JDK, "bin/keytool"), "-genkeypair", "-v",
         "-keystore", KEYSTORE, "-alias", KEY_ALIAS,
         "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000",
         "-storepass", KS_PASS, "-keypass", KS_PASS,
         "-dname", "CN=Repak, O=RahadyanDev, C=ID"])


def main():
    missing = [name for name, value in
               [("BUILD_TOOLS", BT), ("JAVA_HOME", JDK), ("ANDROID_JAR", ANDROID_JAR)]
               if not value]
    if missing:
        sys.exit("Missing toolchain: " + ", ".join(missing)
                 + " (set the environment variables documented at the top)")
    if not KS_PASS:
        sys.exit("Set KEYSTORE_PASS for the existing keystore " + KEYSTORE)
    ensure_keystore()
    run([sys.executable, os.path.join(BASE, "make_icon.py")])
    work = os.path.join(BASE, "build")
    classes = os.path.join(work, "classes")
    dexdir = os.path.join(work, "dex")
    for p in (classes, dexdir):
        if os.path.exists(p):
            shutil.rmtree(p)
        os.makedirs(p)

    compiled = os.path.join(work, "compiled.zip")
    unsigned = os.path.join(work, "unsigned.apk")
    aligned = os.path.join(work, "aligned.apk")
    for p in (compiled, unsigned, aligned):
        if os.path.exists(p):
            os.remove(p)

    run([os.path.join(BT, "aapt2"), "compile", "--dir",
         os.path.join(BASE, "res"), "-o", compiled])
    run([os.path.join(BT, "aapt2"), "link", "-o", unsigned,
         "-I", ANDROID_JAR,
         "--manifest", os.path.join(BASE, "AndroidManifest.xml"),
         "--min-sdk-version", "26", "--target-sdk-version", "35",
         "--version-code", VERSION_CODE, "--version-name", VERSION_NAME,
         compiled])

    java_files = []
    for root, _, files in os.walk(os.path.join(BASE, "src")):
        for fn in files:
            if fn.endswith(".java"):
                java_files.append(os.path.join(root, fn))
    run([os.path.join(JDK, "bin/javac"), "-encoding", "UTF-8",
         "-source", "8", "-target", "8",
         "-bootclasspath", ANDROID_JAR, "-d", classes] + sorted(java_files))

    class_files = []
    for root, _, files in os.walk(classes):
        for fn in files:
            if fn.endswith(".class"):
                class_files.append(os.path.join(root, fn))
    run([os.path.join(BT, "d8"), "--lib", ANDROID_JAR, "--min-api", "26",
         "--output", dexdir] + sorted(class_files))
    run(["zip", "-q", "-j", unsigned, os.path.join(dexdir, "classes.dex")])

    run([os.path.join(BT, "zipalign"), "-f", "-p", "4", unsigned, aligned])
    parent = os.path.dirname(os.path.abspath(OUT))
    if parent:
        os.makedirs(parent, exist_ok=True)
    run([os.path.join(BT, "apksigner"), "sign",
         "--ks", KEYSTORE, "--ks-key-alias", KEY_ALIAS,
         "--ks-pass", "pass:" + KS_PASS, "--key-pass", "pass:" + KS_PASS,
         "--out", OUT, aligned])
    run([os.path.join(BT, "apksigner"), "verify", "--verbose", OUT])
    out = subprocess.run([os.path.join(BT, "aapt2"), "dump", "badging", OUT],
                         check=True, env=env, capture_output=True, text=True).stdout
    print("\n".join(out.splitlines()[:6]))
    print("OK", OUT, os.path.getsize(OUT), "bytes")


if __name__ == "__main__":
    main()
