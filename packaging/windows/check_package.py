"""Checks the Windows app folders, their zips and the sandbox file before anything is handed out.

Threat model T96 (no secret in an app folder), T97 (the sandbox sees one folder, read-only), T98 (the
sums file matches the zips) and T99 (each launcher passes the exact deserialization filter).
build-apps.ps1 runs it; a problem stops the build before any zip is made. It prints file names and
the kind of problem, never the content that matched.

Usage: python check_package.py --apps DIR --pom POM.xml [--wsb FILE.wsb ...] [--sums SHA256SUMS.txt]
"""
from __future__ import annotations

import argparse
import hashlib
import re
import sys
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path, PureWindowsPath

# The one-time code shape: six groups of four letters from the server's alphabet (Codes.ALPHABET).
CODE = re.compile(rb"(?<![A-Z0-9])[A-HJKMNP-TV-Z2-9]{4}(?:-[A-HJKMNP-TV-Z2-9]{4}){5}(?![A-Z0-9])")
FORBIDDEN_DIRS = {"secrets", ".ferforge", ".git", ".ssh", ".idea"}
FORBIDDEN_SUFFIXES = {".env", ".csv", ".pk8", ".pem", ".key", ".p12", ".jks", ".pfx", ".iml"}
# Outside the runtime, an app folder holds only these kinds of file.
APP_SUFFIXES = {".exe", ".ico", ".jar", ".cfg", ".txt"}
APP_NAMES = {".jpackage.xml"}
TEXT_SUFFIXES = {".txt", ".cfg", ".xml", ".json", ".properties", ".csv", ".env", ".md", ".yml", ".yaml", ""}
TEXT_LIMIT = 4 * 1024 * 1024


def forbidden(name: str) -> str | None:
    """Why a file or jar entry name is forbidden, or None."""
    parts = [p for p in re.split(r"[\\/]", name.lower()) if p]
    if any(p in FORBIDDEN_DIRS for p in parts[:-1]) or (parts and parts[-1] in FORBIDDEN_DIRS):
        return "a secrets, key, source-control or IDE folder"
    leaf = parts[-1] if parts else ""
    if leaf == ".env" or leaf.startswith(".env.") or any(leaf.endswith(s) for s in FORBIDDEN_SUFFIXES):
        return "a secret-shaped file name"
    if re.search(r"(^|/)[^/]*tests?\.class$", "/".join(parts)) or "/test-classes/" in "/" + "/".join(parts) + "/":
        return "test code (ASVS v5.0.0-15.2.3)"
    return None


def serial_filter_from_pom(pom: Path) -> str:
    text = pom.read_text(encoding="utf-8")
    m = re.search(r"<ferforge\.serialFilter>([^<]+)</ferforge\.serialFilter>", text)
    if not m:
        raise SystemExit(f"{pom}: no ferforge.serialFilter property")
    return m.group(1).strip()


def check_app(folder: Path, pattern: str) -> list[str]:
    problems = []
    runtime = folder / "runtime"
    if not (runtime / "release").is_file() or not (runtime / "bin" / "server" / "jvm.dll").is_file():
        problems.append(f"{folder.name}: no bundled Java runtime")
    if not list(folder.glob("*.exe")):
        problems.append(f"{folder.name}: no launcher")
    for path in sorted(p for p in folder.rglob("*") if p.is_file()):
        rel = path.relative_to(folder).as_posix()
        in_runtime = rel.startswith("runtime/")
        why = forbidden(rel)
        if why:
            problems.append(f"{folder.name}/{rel}: {why}")
            continue
        if not in_runtime and path.suffix.lower() not in APP_SUFFIXES and path.name not in APP_NAMES:
            problems.append(f"{folder.name}/{rel}: not on the list of files an app folder may hold")
            continue
        if path.suffix.lower() == ".jar":
            problems += check_jar(path, f"{folder.name}/{rel}")
        elif path.suffix.lower() in TEXT_SUFFIXES and path.stat().st_size <= TEXT_LIMIT and not rel.endswith("lib/modules"):
            if CODE.search(path.read_bytes()):
                problems.append(f"{folder.name}/{rel}: holds text shaped like a one-time code")
    # two versions of one library in the same folder: Java may load the old one (a stale build)
    seen = {}
    for jar in sorted((folder / "app").glob("*.jar")):
        match = re.match(r"^(.*?)-(\d[\w.\-]*)\.jar$", jar.name)
        artifact = match.group(1) if match else jar.stem
        if artifact in seen:
            problems.append(f"{folder.name}/app: two versions of {artifact} ({seen[artifact]} and {jar.name})")
        seen[artifact] = jar.name
    cfgs = list((folder / "app").glob("*.cfg"))
    if not cfgs:
        problems.append(f"{folder.name}: no launcher settings (app/*.cfg)")
    for cfg in cfgs:
        problems += check_cfg(cfg, pattern, f"{folder.name}/app/{cfg.name}")
    return problems


def check_jar(jar: Path, label: str) -> list[str]:
    problems = []
    try:
        with zipfile.ZipFile(jar) as z:
            for info in z.infolist():
                why = forbidden(info.filename)
                if why:
                    problems.append(f"{label}!{info.filename}: {why}")
                elif (Path(info.filename).suffix.lower() in TEXT_SUFFIXES - {""} and info.file_size <= TEXT_LIMIT
                      and CODE.search(z.read(info))):
                    problems.append(f"{label}!{info.filename}: holds text shaped like a one-time code")
    except zipfile.BadZipFile:
        problems.append(f"{label}: not a readable jar")
    return problems


def check_cfg(cfg: Path, pattern: str, label: str) -> list[str]:
    """The launcher passes -Djdk.serialFilter equal to the pattern; jpackage writes a `$` as `\\$`."""
    options = [line.split("=", 1)[1] for line in cfg.read_text(encoding="utf-8").splitlines()
               if line.startswith("java-options=")]
    filters = [o for o in options if o.startswith("-Djdk.serialFilter=")]
    if len(filters) != 1:
        return [f"{label}: expected one -Djdk.serialFilter option, found {len(filters)}"]
    value = filters[0][len("-Djdk.serialFilter="):].replace("\\$", "$")
    if value != pattern:
        return [f"{label}: the deserialization filter differs from the pom's pattern"]
    return []


def check_wsb(wsb: Path, apps: Path) -> list[str]:
    label = wsb.name
    try:
        root = ET.parse(wsb).getroot()
    except ET.ParseError:
        return [f"{label}: not a readable sandbox file"]
    folders = root.findall("./MappedFolders/MappedFolder")
    if len(folders) != 1:
        return [f"{label}: maps {len(folders)} folders; exactly one (the app folders) is allowed"]
    problems = []
    host = (folders[0].findtext("HostFolder") or "").strip()
    read_only = (folders[0].findtext("ReadOnly") or "").strip().lower()
    if read_only != "true":
        problems.append(f"{label}: the mapped folder is not read-only")
    host_parts = [p.lower() for p in PureWindowsPath(host).parts]
    if any(p in FORBIDDEN_DIRS for p in host_parts):
        problems.append(f"{label}: maps a secrets, key or source-control folder")
    if PureWindowsPath(host) != PureWindowsPath(str(apps.resolve())):
        problems.append(f"{label}: maps a folder other than the app folders")
    if len(host_parts) <= 3 and len(host_parts) >= 2 and host_parts[1] == "users":
        problems.append(f"{label}: maps a whole user folder")
    return problems


def check_sums(sums: Path) -> list[str]:
    problems, listed = [], set()
    for line in sums.read_text(encoding="utf-8").splitlines():
        if not line.strip():
            continue
        digest, name = line.split(maxsplit=1)
        name = name.lstrip("*").strip()
        listed.add(name)
        target = sums.parent / name
        if not target.is_file():
            problems.append(f"{sums.name}: lists {name}, which is missing")
        elif hashlib.sha256(target.read_bytes()).hexdigest() != digest.lower():
            problems.append(f"{sums.name}: the SHA-256 of {name} does not match")
    for z in sums.parent.glob("*.zip"):
        if z.name not in listed:
            problems.append(f"{sums.name}: {z.name} is not listed")
    return problems


def check(apps: Path, pom: Path, wsbs: list[Path], sums: Path | None) -> list[str]:
    pattern = serial_filter_from_pom(pom)
    folders = [p for p in sorted(apps.iterdir()) if p.is_dir()]
    problems = [] if folders else [f"{apps}: no app folder"]
    for stray in (p for p in apps.iterdir() if p.is_file()):
        problems.append(f"{stray.name}: a loose file next to the app folders")
    for folder in folders:
        problems += check_app(folder, pattern)
    for wsb in wsbs:
        problems += check_wsb(wsb, apps)
    if sums is not None:
        problems += check_sums(sums)
    return problems


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--apps", required=True, type=Path)
    parser.add_argument("--pom", required=True, type=Path)
    parser.add_argument("--wsb", action="append", type=Path, default=[])
    parser.add_argument("--sums", type=Path)
    a = parser.parse_args(argv)
    problems = check(a.apps, a.pom, a.wsb, a.sums)
    for p in problems:
        print("PROBLEM " + p)
    print(f"checked {a.apps}: {len(problems)} problem(s)")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
