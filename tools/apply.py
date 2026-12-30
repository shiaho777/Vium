import argparse
from pathlib import Path
import re
import shutil
import subprocess


ROOT = Path(__file__).resolve().parents[1]
OVERLAY = ROOT / "overlay"


def git(src, *args, data=None):
    return subprocess.run(
        ["git", "-C", src, *args], text=True, check=True, input=data,
        stdout=subprocess.PIPE,
    ).stdout.strip()


def check_path(src, name):
    path = src / name
    if path.resolve() != path or not path.is_relative_to(src):
        raise SystemExit(f"Unsafe target path: {name}")
    return path


def check_patches(src, patches, applied):
    expected = {}
    for patch in patches:
        name = None
        for line in patch.read_bytes().splitlines():
            if line.startswith(b"diff --git "):
                name = line.split()[2][2:].decode()
            elif name and line.startswith(b"index "):
                pair = line.split()[1].decode().split("..")
                if len(pair) != 2 or name in expected:
                    raise SystemExit(f"Invalid patch entry: {name}")
                expected[name] = pair[int(applied)]
                name = None
    present = {}
    for name, digest in expected.items():
        path = check_path(src, name)
        if digest == "0" * 40:
            if path.exists():
                raise SystemExit(f"Expected a deleted file: {name}")
        elif not path.is_file():
            raise SystemExit(f"Missing file: {name}")
        else:
            present[name] = digest
    hashes = git(src, "hash-object", "--no-filters", "--stdin-paths",
                 data="".join(name + "\n" for name in present)).splitlines()
    if len(hashes) != len(present):
        raise SystemExit("Incomplete Git file check")
    for (name, digest), actual in zip(present.items(), hashes):
        if digest != actual:
            raise SystemExit(f"Unexpected file contents: {name}")
    return len(expected)


def check_overlay(src, files, applied):
    for original in files:
        name = original.relative_to(OVERLAY)
        target = check_path(src, name)
        if applied:
            if not target.is_file() or original.read_bytes() != target.read_bytes():
                raise SystemExit(f"Overlay mismatch: {name}")
        elif target.exists():
            raise SystemExit(f"Refusing to overwrite: {name}")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("src", type=Path)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--check", action="store_true")
    mode.add_argument("--verify", action="store_true")
    args = parser.parse_args()
    src = args.src.resolve(strict=True)
    if Path(git(src, "rev-parse", "--show-toplevel")).resolve() != src:
        parser.error("Expected the root of a Chromium checkout")
    revision = (ROOT / "CHROMIUM_REVISION").read_text().strip()
    if not re.fullmatch("[a-f0-9]{40}", revision) or git(src, "rev-parse", "HEAD") != revision:
        parser.error(f"Expected Chromium revision {revision}")
    patches = sorted((ROOT / "patches").rglob("*.patch"))
    files = sorted(p for p in OVERLAY.rglob("*") if p.is_file() and p.name != ".DS_Store")
    if not patches or not files:
        parser.error("Incomplete Vium checkout")
    count = check_patches(src, patches, args.verify)
    check_overlay(src, files, args.verify)
    if not args.verify:
        git(src, "apply", "--check", "--whitespace=nowarn", *patches)
        if not args.check:
            git(src, "apply", "--whitespace=nowarn", *patches)
            for original in files:
                target = src / original.relative_to(OVERLAY)
                target.parent.mkdir(parents=True, exist_ok=True)
                with original.open("rb") as source, target.open("xb") as dest:
                    shutil.copyfileobj(source, dest)
                target.chmod(0o755 if original.stat().st_mode & 0o111 else 0o644)
            check_patches(src, patches, True)
            check_overlay(src, files, True)
    print(f"OK: {len(patches)} patches, {count} upstream files, {len(files)} Vium files")


if __name__ == "__main__":
    main()
