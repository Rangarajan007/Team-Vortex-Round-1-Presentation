#!/usr/bin/env python3
"""Refresh a vendored (read-only) copy from a local checkout of the repository that owns it.

    python tools/sync_vendor.py <vendor-name> <path-to-that-repository>           copy it over
    python tools/sync_vendor.py <vendor-name> <path-to-that-repository> --check   only say whether it is up to date

Never edit files under vendor/ by hand: change them in the repository that owns them, then run this.
"""
import filecmp, shutil, sys
from pathlib import Path

PKG = Path("src/main/kotlin/com/webapp/edithai/clash")
VENDORS = {'voice-language': ['core', 'voice']}

def files(root: Path):
    return sorted(p.relative_to(root) for p in root.rglob("*.kt")) if root.exists() else []

def main(argv):
    args = [a for a in argv if not a.startswith("--")]
    check = "--check" in argv
    if len(args) != 2 or args[0] not in VENDORS:
        print(__doc__); print("vendor names here:", ", ".join(VENDORS)); return 2
    name, upstream = args[0], Path(args[1])
    here = Path(__file__).resolve().parent.parent
    differ = 0
    for d in VENDORS[name]:
        src, dst = upstream / PKG / d, here / "vendor" / name / PKG / d
        if not src.is_dir():
            print(f"not found: {src}  (is that the right repository?)"); return 2
        s, t = files(src), files(dst)
        for rel in sorted(set(s) | set(t)):
            a, b = src / rel, dst / rel
            same = rel in s and rel in t and filecmp.cmp(a, b, shallow=False)
            if same: continue
            differ += 1
            print(("differs: " if rel in s and rel in t else "new:     " if rel in s else "removed: ") + f"{d}/{rel}")
            if not check:
                if rel in s: b.parent.mkdir(parents=True, exist_ok=True); shutil.copy2(a, b)
                else: b.unlink()
    print(("out of date" if check else "updated") + f": {differ} file(s)" if differ else "vendor/" + name + " is up to date")
    return 1 if (check and differ) else 0

if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
