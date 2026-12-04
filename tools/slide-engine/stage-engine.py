"""Stage only the native engine, resources, and Java bindings from a matching upstream build."""

import argparse
import hashlib
from pathlib import Path
import shutil
from zipfile import ZipFile

PINNED_VERSION = "26.8.3.1"
ADAPTER_NAMES = ("DirectBufferAllocator.java", "Document.java", "LibreOfficeKit.java", "Office.java")


def stage(args):
    output = Path(args.output_dir).resolve()
    apk = Path(args.apk).resolve()
    java = Path(args.upstream_root) / "android/Bootstrap/src/org/libreoffice/kit"
    checksum = hashlib.file_digest(apk.open("rb"), "sha256").hexdigest()
    if args.proof:
        hardened = False
    else:
        if args.version != PINNED_VERSION or not args.hardened_checksum:
            raise ValueError("A release runtime needs the pinned source version and hardened checksum")
        if Path(args.hardened_checksum).read_text().split()[0] != checksum:
            raise ValueError("The native APK does not match the hardened build")
        hardened = True

    if output.exists() and any(output.iterdir()):
        raise ValueError("Use a new empty engine directory")
    output.mkdir(parents=True, exist_ok=True)
    with ZipFile(apk) as archive:
        paths = archive.namelist()
        if f"lib/{args.abi}/liblo-native-code.so" not in paths:
            raise ValueError("The APK is missing the requested architecture")
        if "assets/program/versionrc" not in paths or "assets/unpack/program/sofficerc" not in paths:
            raise ValueError("The APK is missing LibreOffice runtime resources")
        for member in paths:
            if member.endswith("/"):
                continue
            if member.startswith("assets/"):
                relative = member
            elif member.startswith(f"lib/{args.abi}/") and member.endswith(".so"):
                relative = "jniLibs/" + member[len("lib/"):]
            else:
                continue
            target = (output / relative).resolve()
            if not target.is_relative_to(output) or "\\" in relative:
                raise ValueError("Native APK contains an invalid entry")
            target.parent.mkdir(parents=True, exist_ok=True)
            with archive.open(member) as source, target.open("wb") as stream:
                shutil.copyfileobj(source, stream)

    target_java = output / "java/org/libreoffice/kit"
    target_java.mkdir(parents=True)
    for name in ADAPTER_NAMES:
        shutil.copyfile(java / name, target_java / name)
    wrapper = target_java / "LibreOfficeKit.java"
    code = wrapper.read_text(encoding="utf-8")
    if code.count("void init(Activity activity)") != 1:
        raise ValueError("Unsupported upstream LibreOfficeKit binding")
    code = code.replace("import android.app.Activity;", "import android.content.Context;")
    code = code.replace("void init(Activity activity)", "void init(Context activity)")
    code = code.replace("activity.getApplication()", "activity.getApplicationContext()")
    code = code.replace("        redirectStdio(true);", "")
    wrapper.write_text(code, encoding="utf-8")
    (output / "assets/penaringan-engine-version.txt").write_text(f"{args.version}-{checksum}\n", encoding="utf-8")
    for name in ("COPYING", "COPYING.MPL"):
        license_file = Path(args.upstream_root) / name
        if license_file.is_file():
            shutil.copyfile(license_file, output / "assets" / name)
        elif not args.proof:
            raise ValueError(f"Upstream runtime license missing: {name}")
    notice = f"LibreOffice core {args.version}, https://github.com/LibreOffice/core/tree/libreoffice-{args.version}\n"
    notice += "See the project slide-engine scripts for the native build and JNI adapter changes.\n"
    (output / "assets/NOTICE-penaringan-engine.txt").write_text(notice, encoding="utf-8")
    (output / "engine.properties").write_text(
        f"version={args.version}\nhardened={str(hardened).lower()}\nsha256={checksum}\n",
        encoding="utf-8",
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True)
    parser.add_argument("--version", required=True)
    parser.add_argument("--abi", choices=("arm64-v8a", "x86_64"), required=True)
    parser.add_argument("--upstream-root", required=True)
    parser.add_argument("--output-dir", required=True)
    parser.add_argument("--hardened-checksum")
    parser.add_argument("--proof", action="store_true")
    stage(parser.parse_args())
