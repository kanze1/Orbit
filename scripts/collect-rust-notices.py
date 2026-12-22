"""Collect Rust distribution material for both Orbit Android release ABIs.

Run from the Windows builder after scripts/build-network.ps1. Uses the actual
locked Cargo sources and rust-docs component. No credentials or user config are
read for publishing. Requires Python 3.11+, cargo, rustc and Git on PATH.
"""
import argparse
from hashlib import sha256
from html.parser import HTMLParser
from io import BytesIO
import json
from pathlib import Path
import re
import subprocess
import tarfile
from tempfile import TemporaryDirectory
import tomllib
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

BASE = Path(__file__).resolve().parents[1]
ET = BASE / ".build/easytier-src"
NOTICES = BASE / "notices/rust-runtime"
OUT = BASE / ".build/oss-rust"
TARGETS = ("aarch64-linux-android", "x86_64-linux-android")
ET_REV = "8428a89d2dabc94c97d370ec607c6ca142473626"
NORMAL = "normal,no-proc-macro"
BUILD = "normal,build"
PREFIX = "Orbit-Rust-Rebuild/"
LEGAL = re.compile(r"^(licen[sc]e|copyright|copying|notice|unlicense)", re.I)
EXTRA = {
    "guarden": ("guarden", "LICENSE"),
    "guarden-macros": ("guarden", "LICENSE"),
    "boringtun-easytier": ("boringtun-easytier", "LICENSE.md"),
    "delegate": ("delegate", "LICENSE-MIT"),
    "prost-reflect": ("prost-reflect", "LICENSE-MIT"),
    "prost-reflect-build": ("prost-reflect", "LICENSE-MIT"),
    "prost-reflect-derive": ("prost-reflect", "LICENSE-MIT"),
}


def run(*args):
    return subprocess.check_output(args, cwd=BASE)


def clean(data):
    text = "\n".join(line.rstrip() for line in data.decode("utf-8-sig").splitlines()).strip()
    return text


def require(ok, explanation):
    if not ok:
        raise ValueError(explanation)


def restore(archive):
    """Restore only the library subtree. Never replace an existing checkout."""
    require(not ET.exists(), "EasyTier already exists. Use a fresh Orbit source directory.")
    ET.parent.mkdir(exist_ok=True)
    prefix = PREFIX + "sources/EasyTier/"
    with ZipFile(archive) as z, TemporaryDirectory(dir=ET.parent) as tmp:
        staging = Path(tmp) / "easytier-src"
        for entry in z.infolist():
            if not entry.filename.startswith(prefix) or entry.is_dir():
                continue
            name = entry.filename.removeprefix(prefix)
            require(not (":" in name or "\\" in name or name.startswith("/") or
                         any(part in {"", ".", "..", ".git"} for part in name.split("/"))),
                    "Invalid EasyTier archive path")
            path = staging / name
            path.parent.mkdir(parents=True, exist_ok=True)
            with path.open("xb") as file:
                file.write(z.read(entry))
        for relative in ("Cargo.toml", "LICENSE", "easytier/Cargo.toml", "easytier-rpc-build/Cargo.toml"):
            require((staging / relative).is_file(), "Incomplete EasyTier archive")
        staging.rename(ET)
    print("Restored .build/easytier-src. Build with -UseLocalEasyTier.")


def tree(target, edges):
    data = run("cargo", "tree", "--manifest-path", "network/Cargo.toml", "--target", target,
               "--locked", "--offline", "--edges", edges, "--prefix", "none", "--format", "{p}")
    result = set()
    for line in data.decode("utf8").splitlines():
        name, version, *_ = line.split()
        require(version.startswith("v"), f"Unexpected cargo tree format: {name}")
        result.add((name, version[1:]))
    return result


def packages():
    rust = run("rustc", "-Vv").decode("utf8")
    host = next(line.split()[1] for line in rust.splitlines() if line.startswith("host: "))
    require(host == "x86_64-pc-windows-msvc", "Collect from the Windows x64 release builder")
    metadata = {}
    for target in (*TARGETS, host):
        data = run("cargo", "metadata", "--locked", "--offline", "--format-version", "1",
                   "--manifest-path", "network/Cargo.toml", "--filter-platform", target)
        for crate in json.loads(data)["packages"]:
            key = crate["name"], crate["version"]
            if key in metadata:
                require(metadata[key]["id"] == crate["id"], f"Ambiguous source for {key}")
            metadata[key] = crate
    graphs = {target: (tree(target, NORMAL), tree(target, BUILD)) for target in TARGETS}
    for target, (normal, all_deps) in graphs.items():
        require(normal <= all_deps, f"Inconsistent graphs: {target}")
        print(target, len(normal), "normal,", len(all_deps), "including build dependencies")
    active = set.union(*(all_deps for _, all_deps in graphs.values()))
    lock = tomllib.loads((BASE / "network/Cargo.lock").read_text(encoding="utf8"))["package"]
    checksums = {(p["name"], p["version"], p.get("source")): p.get("checksum") for p in lock}
    for name, version in sorted(active):
        pkg = metadata[(name, version)]
        pkg["checksum"] = checksums[(name, version, pkg["source"])]
        pkg["targets"] = {
            target: ("normal" if (name, version) in normal else "build")
            for target, (normal, build) in graphs.items() if (name, version) in build
        }
        yield pkg


def git_root(path):
    return Path(run("git", "-C", path, "rev-parse", "--show-toplevel").decode().strip())


def origin(pkg):
    name, version, src = pkg["name"], pkg["version"], pkg["source"]
    if src and src.startswith("registry+"):
        require(src == "registry+https://github.com/rust-lang/crates.io-index", "Unrecognized registry")
        return f"https://static.crates.io/crates/{name}/{name}-{version}.crate"
    if src and src.startswith("git+https://github.com/"):
        url, revision = src[4:].split("#")
        return url.split("?")[0].removesuffix(".git") + "/tree/" + revision
    if name in ("easytier", "easytier-rpc-build"):
        return f"https://github.com/EasyTier/EasyTier/tree/{ET_REV}/{name}"
    require(name == "orbit-net", f"Unrecognized path dependency {name}")
    return "network/ (accompanying source)"


def licence(pkg):
    specific = {"orbit-net": "GPL-3.0-only", "easytier": "LGPL-3.0",
                "easytier-rpc-build": "LGPL-3.0", "webpki": "ISC-style (see LICENSE)"}
    value = pkg["license"] or specific.get(pkg["name"])
    require(value, f"Missing source license {pkg['name']}")
    return value


def license_texts(pkg, all_dirs):
    root = Path(pkg["manifest_path"]).parent
    name = pkg["name"]
    if name == "orbit-net":
        yield "GPL-3.0-only", clean((BASE / "android/LICENSE.txt").read_bytes())
        return
    for path in sorted(root.rglob("*")):
        if not path.is_file() or not (LEGAL.match(path.name) or path.parent.name.lower() == "licenses") or path.suffix == ".yml":
            continue
        body = clean(path.read_bytes())
        if body == "../LICENSE":
            if name in ("easytier", "easytier-rpc-build"):
                body = clean((ET / "LICENSE").read_bytes())
            else:
                require(name in EXTRA, f"Unresolved license link for {name}")
                continue
        yield path.relative_to(root).as_posix(), body
    # Several crates omit the workspace's license from their individual .crate.
    if name in EXTRA:
        stem, path = EXTRA[name]
        commit = json.loads((root / ".cargo_vcs_info.json").read_bytes())["git"]["sha1"]
        url = pkg["repository"].removesuffix(".git") + f"/blob/{commit}/{path}"
        yield url, clean((NOTICES / f"{stem}-LICENSE.txt").read_bytes())
    if name in ("rust-i18n-macro", "rust-i18n-support", "prost-wkt-build", "prost-wkt-types"):
        owner = "rust-i18n" if name.startswith("rust-i18n") else "prost-wkt"
        other = all_dirs[(owner, pkg["version"])]
        def revision(folder):
            return json.loads((folder / ".cargo_vcs_info.json").read_bytes())["git"]["sha1"]
        require(revision(root) == revision(other), f"Workspace revision changed for {name}")
        yield owner + "/LICENSE", clean((other / "LICENSE").read_bytes())
    if name == "thunk-rs":
        yield "workspace/LICENSE", clean((git_root(root) / "LICENSE").read_bytes())
    if name == "tun-easytier":
        yield "src/lib.rs", clean((root / "src/lib.rs").read_bytes()).split("\n\n", 1)[0]
    if name == "encoding-utils":
        # The crate declares MIT and the author, but ships no separate copyright file.
        require(pkg["license"] == "MIT" and pkg["authors"] == ["a632079"], "Review encoding-utils metadata")
        mit = (NOTICES / "delegate-LICENSE.txt").read_text(encoding="utf8")
        yield "Cargo.toml authors and MIT terms", "Author listed in Cargo.toml: a632079\n\n" + mit[mit.index("Permission is hereby granted"):].strip()
    if name == "siphasher":
        yield "Apache-2.0 terms referenced by COPYING", clean((all_dirs[("crc-catalog", "2.4.0")] / "LICENSES/Apache-2.0.txt").read_bytes())


class RustLibrary(HTMLParser):
    """Retain the Rust distribution's copyright and license texts in plain text."""
    def __init__(self):
        super().__init__()
        self.parts = []
        self.in_body = False
        self.blocks = 0

    def handle_starttag(self, tag, attrs):
        if tag == "body":
            self.in_body = True
        if tag == "pre":
            self.blocks += 1

    def handle_data(self, data):
        if self.in_body:
            self.parts.append(data)

    def handle_endtag(self, tag):
        if tag == "body":
            self.in_body = False
        if tag in ("li", "h1", "h2", "p", "summary", "pre"):
            self.parts.append("\n")


def write_notices(pkgs):
    sysroot = Path(run("rustc", "--print", "sysroot").decode().strip())
    doc = (sysroot / "share/doc/rust/COPYRIGHT-library.html").read_text(encoding="utf8")
    parser = RustLibrary()
    parser.feed(doc)
    parser.close()
    require(parser.blocks and parser.blocks == doc.count("</pre>"), "Review Rust copyright layout")
    text = re.sub(r"\n{3,}", "\n\n", clean("".join(parser.parts).encode("utf8")))
    (NOTICES / "RustLibrary.txt").write_text(
        run("rustc", "-V").decode().strip() + "\n" + text + "\n", encoding="utf8", newline="\n")
    entries = [
        "Orbit • liborbit_net.so • Cargo license inventory",
        "Includes host build tools and procedural macros. Normal edges are the non-macro",
        "dependency graph, not a claim that every symbol is present in the final binary.",
        "Each license number refers to the full notice text in the second section.",
        "See README.txt for source delivery and relinking instructions.",
    ]
    by_text = {}
    dirs = {(p["name"], p["version"]): Path(p["manifest_path"]).parent for p in pkgs}
    for p in pkgs:
        label = p["name"] + " " + p["version"]
        entries += ["", label + "    " + licence(p), origin(p)]
        if p["checksum"]:
            entries.append("SHA-256 " + p["checksum"])
        entries.append(", ".join(f"{target} ({kind})" for target, kind in p["targets"].items()))
        references = list(license_texts(p, dirs))
        require(references, "Missing license text for " + label)
        for path, body in references:
            require(body, "Empty notice for " + label)
            number = by_text.setdefault(body, len(by_text) + 1)
            entries.append(f"  [{number:03}]  {path}")
    entries += ["", "LICENSES AND NOTICES"]
    for body, number in by_text.items():
        entries += ["", f"----- [{number:03}] -----", "", body]
    (NOTICES / "ThirdParty.txt").write_text("\n".join(entries) + "\n", encoding="utf8", newline="\n")
    print(len(pkgs), "packages,", len(by_text), "unique legal texts")


def put(out, path, data):
    require(".." not in Path(path).parts and not Path(path).anchor and ":" not in path, "Path outside archive")
    require(Path(path).suffix.lower() not in {".exe", ".dll", ".pfx", ".key", ".apk", ".p12", ".jks",
                                             ".keystore", ".pem", ".obj", ".o", ".lib", ".so", ".a"},
            "Unexpected file in " + path)
    require(not re.search(rb"-----BEGIN (?:[A-Z]+ )?PRIVATE KEY-----\r?\n", data), "Private key marker in " + path)
    entry = ZipInfo(PREFIX + path)
    entry.compress_type = ZIP_DEFLATED
    out.writestr(entry, data)


def git_files(out, root, revision, dest, paths):
    require(run("git", "-C", root, "rev-parse", "HEAD").decode().strip() == revision, f"Unexpected {dest} revision")
    require(not run("git", "-C", root, "status", "--porcelain", "--untracked-files=no"), f"Modified {dest} checkout")
    archive = run("git", "-C", root, "archive", "--format=zip", revision, "--", *paths)
    with ZipFile(BytesIO(archive)) as z:
        for file in sorted(z.namelist()):
            if file.endswith("/") or file.startswith(("easytier/third_party/", "fuzz/")):
                continue
            put(out, dest + "/" + file, z.read(file))


def registry_files(out, label, archive, checksum):
    data = archive.read_bytes()
    require(sha256(data).hexdigest() == checksum, f"Crate checksum failed for {label}")
    # Preserve compiled sources including DER templates, DFA data and examples
    # used by include_*! macros. Omit dedicated test fixtures and Windows objects.
    with tarfile.open(fileobj=BytesIO(data), mode="r:gz") as tar:
        for entry in tar:
            require(entry.isfile() and entry.name.startswith(label + "/"), f"Unexpected file in {label}")
            relative = entry.name[len(label) + 1:]
            if relative.startswith(("tests/", "benches/", "fuzz/", "third-party/chromium/data/")):
                continue
            if relative.endswith((".o", ".gpg.key")) or relative in {
                "src/rsa/signature_rsa_example_private_key.der",
                "src/rsa/signature_rsa_example_public_key.der",
            }:
                continue
            if relative == "src/tests.rs" and label.startswith("rustls-pemfile-"):
                continue
            put(out, "sources/crates/" + entry.name, tar.extractfile(entry).read())


def write_sources(pkgs):
    OUT.mkdir(parents=True, exist_ok=True)
    release = OUT / "Orbit-Rust-Rebuild.zip"
    with ZipFile(release, "w") as out:
        for file in sorted(NOTICES.glob("*.txt")):
            put(out, "notices/rust-runtime/" + file.name, file.read_bytes())
        put(out, "LICENSE", (BASE / "android/LICENSE.txt").read_bytes())
        put(out, "notices/EasyTier-LGPL3.txt", (BASE / "notices/EasyTier-LGPL3.txt").read_bytes())
        for file in ("network/Cargo.toml", "network/Cargo.lock", "network/peer.toml", "scripts/build-network.ps1",
                     "scripts/collect-rust-notices.py"):
            put(out, file, (BASE / file).read_bytes())
        for file in sorted((BASE / "network/src").rglob("*.rs")):
            put(out, file.relative_to(BASE).as_posix(), file.read_bytes())
        git_files(out, ET, ET_REV, "sources/EasyTier", ["Cargo.toml", "LICENSE", "README.md", "easytier", "easytier-rpc-build"])
        for p in pkgs:
            if "normal" not in p["targets"].values() or not p["source"]:
                continue
            root = Path(p["manifest_path"]).parent
            label = p["name"] + "-" + p["version"]
            if p["source"].startswith("git+"):
                git_files(out, git_root(root), p["source"].split("#")[1], "sources/git/" + label, ["."])
            else:
                archive = root.parents[2] / "cache" / root.parent.name / (label + ".crate")
                registry_files(out, label, archive, p["checksum"])
        put(out, "README.txt", (NOTICES / "README.txt").read_bytes())
    print(release.name, release.stat().st_size, sha256(release.read_bytes()).hexdigest())


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--restore", type=Path, metavar="ZIP", help="restore EasyTier from a trusted Orbit-Rust-Rebuild.zip")
    args = cli.parse_args()
    if args.restore:
        restore(args.restore)
    else:
        crates = list(packages())
        write_notices(crates)
        write_sources(crates)
