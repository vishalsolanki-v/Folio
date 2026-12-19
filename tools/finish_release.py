"""Last steps of a release, for the APK signed with the real key:

    python tools/finish_release.py path/to/app-release.apk "18 December 2026"

Checks the APK the way docs/RELEASE_CHECKLIST.md asks (signer, version, permissions, 16 KB alignment, no dependency
block), copies it to Folio-<version>.apk next to it, and fills in version, date, size and SHA-256 in README.md and the
date in CHANGELOG.md. Changes nothing when a check fails. Needs ANDROID_HOME; uses no network.
"""
import hashlib, os, pathlib, re, shutil, subprocess, sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
CERTIFICATE = "19bf74536960acb7421491ba83096bf9f68ac68ea7ad5547810c557c328fe218"


def tool(name, *args):
    folder = max((pathlib.Path(os.environ["ANDROID_HOME"]) / "build-tools").iterdir(), key=lambda p: ("-" not in p.name, [int(n) for n in re.findall(r"\d+", p.name)]))
    path = next(p for p in (folder / name, folder / f"{name}.exe", folder / f"{name}.bat") if p.exists())
    done = subprocess.run([str(path), *args], capture_output=True, text=True)
    return done.returncode, done.stdout + done.stderr


def check(what, ok, detail=""):
    print(("ok    " if ok else "FAIL  ") + what + (f": {detail}" if detail else ""))
    if not ok:
        sys.exit("Nothing was changed.")


def replace(text, pattern, new, where):
    text, count = re.subn(pattern, lambda _: new, text, flags=re.M)
    check(f"{where} has a place for {new[:60]!r}", count >= 1)
    return text


def main(apk, date):
    apk = pathlib.Path(apk)
    gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
    version = re.search(r'versionName = "([^"]+)"', gradle)[1]
    code = re.search(r"versionCode = (\d+)", gradle)[1]

    verified, signer = tool("apksigner", "verify", "--print-certs", str(apk))
    check("signed with Folio's release key", verified == 0 and CERTIFICATE in signer.replace(":", "").lower())
    _, badging = tool("aapt2", "dump", "badging", str(apk))
    check("is this version", f"package: name='online.vishalsolanki.folio' versionCode='{code}' versionName='{version}'" in badging, f"{version} ({code})")
    read, permissions = tool("aapt2", "dump", "permissions", str(apk))
    asked = set(re.findall(r"uses-permission[\w-]*: name='([^']+)'", permissions))
    check("asks for no permissions", read == 0 and asked <= {"online.vishalsolanki.folio.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"}, ", ".join(asked))
    check("aligned for 16 KB pages", tool("zipalign", "-c", "-P", "16", "4", str(apk))[0] == 0)
    data = apk.read_bytes()
    check("no dependency block", (0x504B4453).to_bytes(4, "little") not in data[data.rfind(b"APK Sig Block 42") - 200_000:] if b"APK Sig Block 42" in data else False)

    digest = hashlib.sha256(data).hexdigest()
    size = f"{len(data) / 1e6:.1f} MB"
    readme = (ROOT / "README.md").read_text(encoding="utf-8")
    for pattern, new in (
        (r"badge/version-[\d.]+-", f"badge/version-{version}-"),
        (r"^\| \*\*Version\*\* \|.*$", f"| **Version** | {version} ({date}) |"),
        (r"^\| \*\*Size\*\* \|.*$", f"| **Size** | {size} |"),
        (r"^\| \*\*SHA-256\*\* \|.*$", f"| **SHA-256** | `{digest}` |"),
        (r"Folio-[\d.]+\d\.apk", f"Folio-{version}.apk"),
    ):
        readme = replace(readme, pattern, new, "README.md")
    changes = (ROOT / "CHANGELOG.md").read_text(encoding="utf-8")
    changes = replace(changes, rf"^## {re.escape(version)} \(.*\)$", f"## {version} ({date})", "CHANGELOG.md")

    shutil.copyfile(apk, apk.with_name(f"Folio-{version}.apk"))
    (ROOT / "README.md").write_text(readme, encoding="utf-8", newline="\n")
    (ROOT / "CHANGELOG.md").write_text(changes, encoding="utf-8", newline="\n")
    print(f"\nFolio-{version}.apk  {size}\nsha256 {digest}\n\nNext: docs/RELEASE_CHECKLIST.md, sections 6 and 7.")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(*sys.argv[1:])
