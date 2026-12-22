"""Collect the reviewed Android runtime notices and the Java source supplement.

Run with Python 3.10+ and the Android release build environment. Run once before
assembling the release, then again with --apk PATH to check the signed artifact.
The checked-in DEPENDENCIES.json is a reviewed allowlist. Changes to dependency
versions, binary contents or upstream source archives require a new review.
"""
import argparse
import base64
import gzip
import hashlib
import json
import os
import re
import struct
import subprocess
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from io import BytesIO
from pathlib import Path, PurePosixPath
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / ".build" / "oss-java"
CACHE = BUILD / "sources"
NOTICES = ROOT / "notices" / "android-runtime"
LOCK = NOTICES / "DEPENDENCIES.json"
PSL = "okhttp3/internal/publicsuffix/"
BEEP = "res/raw/zxing_beep.ogg"
FLATBUFFERS = "https://repo.maven.apache.org/maven2/com/google/flatbuffers/flatbuffers-java/1.12.0/"
EMOJI = ("https://android.googlesource.com/platform/external/noto-fonts/"
         "+/refs/tags/android-13.0.0_r35/emoji-compat-flatbuffers/")


def emoji_sources():
    # AndroidX Emoji2 relocates FlatBuffers and its generated metadata readers
    # into libs/repackaged.jar. Neither appears in the Maven dependency graph.
    files = {}
    for name, digest in [
        ("flatbuffers-java-1.12.0.pom", "cb226baf546260770f21e8152a6aa88ba15230d739f750df480f2a668d43e0eb"),
        ("flatbuffers-java-1.12.0-sources.jar", "6522155eaadf630f60c05154c4f79505f14675e408d10e0f40c7fbfebf0a21ab"),
    ]:
        files[name] = {"url": FLATBUFFERS + name, "sha256": digest}
    package = "src/java/androidx/text/emoji/flatbuffer/"
    for name, digest in [
        ("build.gradle", "485e37f69771053b38ce9fe1719b8117d15559ac957cfeb6a0f12d77778c26a6"),
        (package + "MetadataItem.java", "035efd4dd11a794355eddb6c7e884428a6cbcd26cb8b1d9bf8eeae7987213370"),
        (package + "MetadataList.java", "2c28c16002e75ce439ebc88202033ee8bbb5fec7cff8efad5a94c1a64f707f33"),
        ("data/emoji_metadata.fbs", "04365978889b87675e766f74ce5cb6d7c7bfad34c610f1a1b5b2b1c99d6f4de8"),
    ]:
        files["metadata-" + PurePosixPath(name).name] = {
            "url": EMOJI + name + "?format=TEXT", "sha256": digest,
            "destination": "sources/emoji-compat-flatbuffers/" + name,
        }
    return files


def sha(data):
    return hashlib.sha256(data).hexdigest()


def resolve(deps):
    dest = BUILD / "runtime.json"
    android = ROOT / "android"
    wrapper = android / ("gradlew.bat" if os.name == "nt" else "gradlew")
    init = Path(__file__).resolve().with_suffix(".gradle")
    subprocess.run([str(wrapper), "-I", str(init), f"-Dorbit.deps={dest}",
                    ":app:orbitRuntimeLicenses", "--console=plain"], cwd=android, check=True)
    binaries = {}
    for row in json.loads(dest.read_bytes()):
        gav, path = row["coordinate"], Path(row["path"])
        if gav not in deps or sha(path.read_bytes()) != deps[gav]["sha256"]:
            raise ValueError(f"Review new or changed Android dependency {gav}")
        binaries[gav] = path
    if missing := deps.keys() - binaries.keys():
        raise ValueError(f"Review removed dependencies {sorted(missing)}")
    return binaries


def fetch(item):
    name, spec = item
    if Path(name).name != name or not spec["url"].startswith("https://"):
        raise ValueError(f"Invalid download entry {name}")
    path = CACHE / name
    if path.exists():
        data = path.read_bytes()
    else:
        with urllib.request.urlopen(spec["url"], timeout=60) as response:
            data = response.read()
        if spec["url"].endswith("?format=TEXT"):
            data = base64.b64decode(data)
    if sha(data) != spec["sha256"]:
        raise ValueError(f"Source digest mismatch for {name}")
    if not path.exists():
        path.write_bytes(data)


def text(data):
    lines = data.decode("utf-8-sig").strip().splitlines()
    return ("\n".join(line.rstrip() for line in lines) + "\n").encode()


def entry(path, name):
    with ZipFile(path) as archive:
        return archive.read(name)


def public_suffixes(source):
    # Reproduce OkHttp's two length-prefixed, sorted UTF-8 rule lists.
    def block(strings):
        body = b"".join(line.encode() + b"\n" for line in sorted(strings))
        return struct.pack(">I", len(body)) + body

    rules = [s.partition("//")[0].strip() for s in source.decode().splitlines()]
    return (block(s for s in rules if s and not s.startswith("!")) +
            block(s[1:] for s in rules if s.startswith("!")))


def collect(deps, binaries):
    def jar(coordinate, path):
        return text(entry(binaries[coordinate], path))

    notices = {
        "Apache-2.0.txt": jar("org.apache.commons:commons-text:1.3", "META-INF/LICENSE.txt"),
        "Commons-Text-NOTICE.txt": jar("org.apache.commons:commons-text:1.3", "META-INF/NOTICE.txt"),
        "Commons-Lang-NOTICE.txt": jar("org.apache.commons:commons-lang3:3.7", "META-INF/NOTICE.txt"),
        "SLF4J-MIT.txt": jar("org.slf4j:slf4j-api:2.0.7", "META-INF/LICENSE.txt"),
        "OkHttp-PSL-NOTICE.txt": jar("com.squareup.okhttp3:okhttp:4.12.0", PSL + "NOTICE"),
        "SearchPreference-MIT.txt": text(entry(CACHE / "SearchPreference-v2.5.1.zip",
                                               "SearchPreference-2.5.1/LICENSE")),
        "ShieldControllerExtensions-MIT.txt": text(entry(CACHE / "ShieldControllerExtensions-1.0.1.zip",
                                                         "ShieldControllerExtensions-1.0.1/LICENSE")),
        "JCodec-BSD-2-Clause.txt": text((CACHE / "jcodec-LICENSE").read_bytes()),
        "ZXing-NOTICE.txt": text((CACHE / "zxing-NOTICE").read_bytes()),
        "MPL-2.0.txt": text((CACHE / "MPL-2.0-plain.txt").read_bytes()),
        "Linux-syscall-note.txt": text((CACHE / "linux-syscall-note").read_bytes()),
        "Linux-GPL-2.0.txt": text((CACHE / "linux-gpl-2").read_bytes()),
        "public_suffix_list.dat": (CACHE / "okhttp-publicsuffixlist.dat").read_bytes(),
    }
    bc = {text(re.sub(b"<[^>]*>", b"", (CACHE / name).read_bytes()))
          for name in ["bouncycastle-LICENSE.html", "bouncycastle-LICENSE-1.81.1.html"]}
    if len(bc) != 1:
        raise ValueError("Bouncy Castle license texts have diverged")
    notices["BouncyCastle-MIT.txt"] = bc.pop()
    compressed = entry(binaries["com.squareup.okhttp3:okhttp:4.12.0"], PSL + "publicsuffixes.gz")
    if gzip.decompress(compressed) != public_suffixes(notices["public_suffix_list.dat"]):
        raise ValueError("OkHttp public suffix source does not reproduce embedded data")

    index = """Orbit Android · Java / Kotlin 与应用资源
Android runtime licenses and source information

本目录列出发布构建解析的直接和传递依赖。优化器可能移除未使用的部分。
各组件由其作者保留版权，许可原文与对应声明均在本目录。
可在发布页下载 Orbit-Android-Java-sources.zip 获取上游源文件及 Maven 元数据。
https://github.com/kanze1/Orbit/releases

应用资源源自 Moonlight Android 和 Artemis，Orbit 修改了界面、图标和交互。
其 GPLv3 许可见上级目录的 LICENSE，原始资源和修改随应用源码发布。
https://github.com/moonlight-stream/moonlight-android
https://github.com/ClassicOldSong/moonlight-android/tree/4de0227fb6ae5c9ad9f7cc486aed7c3571f5f62f

The inventory covers the resolved release classpath before shrinking. See
DEPENDENCIES.json for artifact SHA-256 digests, upstream source URLs and hashes.
Orbit-Android-Java-sources.zip accompanies the application source on the release page.

Apache-2.0
  Apache-2.0.txt applies to entries marked Apache-2.0 below. These include
  AndroidX and Android Open Source Project code, Google Material Components
  and icons, JetBrains Kotlin libraries, Square OkHttp and Okio, JmDNS,
  ZXing and JourneyApps ZXing Android Embedded (including zxing_beep.ogg).
  Retained upstream notices are in Commons-Lang-NOTICE.txt,
  Commons-Text-NOTICE.txt and ZXing-NOTICE.txt.

MIT and BSD
  Bouncy Castle libraries — BouncyCastle-MIT.txt
  SearchPreference — SearchPreference-MIT.txt
  ShieldControllerExtensions — ShieldControllerExtensions-MIT.txt
  SLF4J — SLF4J-MIT.txt
  JCodec — JCodec-BSD-2-Clause.txt

Public Suffix List · MPL-2.0
  OkHttp 内置的公共后缀列表数据适用 MPL 2.0。对应源文件 public_suffix_list.dat
  可在本目录直接查看，也随源码包一同提供。
  OkHttp includes data compiled from the Public Suffix List. The matching
  unmodified source is supplied here as public_suffix_list.dat under MPL 2.0.
  See MPL-2.0.txt and OkHttp-PSL-NOTICE.txt. The source is also available at
  https://github.com/square/okhttp/blob/parent-4.12.0/okhttp/src/test/resources/okhttp3/internal/publicsuffix/public_suffix_list.dat

Input event constants
  KeyMapper references Linux UAPI input-event-codes.h.
  Copyright (c) 1999-2002 Vojtech Pavlik
  Copyright (c) 2015 Hans de Goede <hdegoede@redhat.com>
  GPL-2.0-only WITH Linux-syscall-note
  See Linux-GPL-2.0.txt and Linux-syscall-note.txt.

依赖及版本 / Resolved group, artifact and version
"""
    index += "".join(f"{gav}  {deps[gav]['license']}\n" for gav in sorted(deps))
    notices["NOTICE.txt"] = index.encode()
    return notices


def validate_apk(path, binaries, notices):
    with ZipFile(path) as apk:
        fonts = [n for n in apk.namelist() if n.lower().endswith((".otf", ".ttf", ".woff", ".woff2", ".ttc"))]
        if fonts:
            raise ValueError(f"Review bundled fonts {fonts}")
        beep = entry(binaries["com.journeyapps:zxing-android-embedded:4.3.0"], BEEP)
        if [apk.read(n) for n in apk.namelist() if n.endswith(".ogg")] != [beep]:
            raise ValueError("Review bundled audio")
        if gzip.decompress(apk.read(PSL + "publicsuffixes.gz")) != public_suffixes(notices["public_suffix_list.dat"]):
            raise ValueError("APK public suffix data mismatch")
        for name, data in notices.items():
            if apk.read("assets/licenses/android-runtime/" + name) != data:
                raise ValueError(f"APK notice mismatch for {name}")


def supplement(files, notices, binaries):
    # Include the published sources, not local binaries or Gradle cache paths.
    result = {"android-runtime/" + n: data for n, data in notices.items()}
    result["README.txt"] = b"""Orbit Android runtime sources

See android-runtime/NOTICE.txt and DEPENDENCIES.json for the reviewed
classpath, licenses, source URLs and hashes. The application, native code
and build instructions are distributed separately on the same release page.

sources/ contains Maven source JARs and library trees from three Git tags.
Sample apps, IDE files, screenshots and Gradle wrappers are omitted from
those trees. poms/ contains the corresponding published Maven metadata.
aar-resources/ contains Android resource and manifest inputs from the
resolved AARs, including the QR scanner audio.

Emoji2 1.3.0 embeds Apache-2.0 code from FlatBuffers Java 1.12.0 and the
Android Open Source Project's emoji metadata readers. AndroidX repackages
these under androidx.emoji2.text.flatbuffer. See emoji-sources.json for
the FlatBuffers sources and AOSP schema and reader sources, with SHA-256
digests of their decoded contents. See android-runtime/Apache-2.0.txt.
"""
    result["emoji-sources.json"] = (json.dumps(emoji_sources(), indent=2) + "\n").encode()
    with ZipFile(binaries["androidx.emoji2:emoji2:1.3.0"]) as aar:
        with ZipFile(BytesIO(aar.read("libs/repackaged.jar"))) as repackaged:
            for cls in ["Constants", "MetadataList", "MetadataItem"]:
                code = repackaged.read(f"androidx/emoji2/text/flatbuffer/{cls}.class")
                if b"FLATBUFFERS_1_12_0" not in code:
                    raise ValueError("Review bundled FlatBuffers version")
    for gav, path in binaries.items():
        if path.suffix != ".aar":
            continue
        with ZipFile(path) as aar:
            for file in aar.namelist():
                if file.endswith("/"):
                    continue
                if file.startswith(("res/", "aidl/")) or file in {
                        "AndroidManifest.xml", "proguard.txt", "public.txt", "baseline-prof.txt"}:
                    result["aar-resources/" + gav.replace(":", "-") + "/" + file] = aar.read(file)
    for name, spec in files.items():
        path = CACHE / name
        if "destination" in spec:
            result[spec["destination"]] = path.read_bytes()
        elif name.endswith((".jar", ".pom")):
            result[("poms/" if name.endswith(".pom") else "sources/") + name] = path.read_bytes()
        elif name.endswith(".zip"):
            # Three dependencies publish the corresponding sources as Git tags.
            with ZipFile(path) as z:
                if z.comment.decode() != spec["commit"]:
                    raise ValueError(f"Unexpected Git revision in {name}")
                for file in z.namelist():
                    p = PurePosixPath(file)
                    if file.endswith("/") or any(d in p.parts for d in (".idea", ".github", "app", "screenshots")):
                        continue
                    if p.name in {"gradlew", "gradlew.bat"} or p.suffix == ".jar":
                        continue
                    result["sources/" + file] = z.read(file)
    dest = BUILD / "Orbit-Android-Java-sources.zip"
    with ZipFile(dest, "w") as archive:
        for name, data in sorted(result.items()):
            p = PurePosixPath(name)
            if p.is_absolute() or ".." in p.parts or "\\" in name or ":" in name:
                raise ValueError(f"Invalid source path {name}")
            item = ZipInfo(name)
            item.create_system = 3
            item.external_attr = 0o100644 << 16
            archive.writestr(item, data, compress_type=ZIP_DEFLATED)
    print(f"{dest.name} SHA-256 {sha(dest.read_bytes())}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, help="check embedded notices, fonts, audio and PSL data")
    args = parser.parse_args()
    CACHE.mkdir(parents=True, exist_ok=True)
    lock = json.loads(LOCK.read_bytes())
    deps = lock["dependencies"]
    binaries = resolve(deps)
    files = lock["files"] | emoji_sources()
    with ThreadPoolExecutor(max_workers=6) as pool:
        list(pool.map(fetch, files.items()))
    notices = collect(deps, binaries)
    notices[LOCK.name] = LOCK.read_bytes()
    if args.apk:
        validate_apk(args.apk, binaries, notices)
    else:
        for name, data in notices.items():
            (NOTICES / name).write_bytes(data)
    supplement(files, notices, binaries)
    print(f"Checked {len(deps)} Android dependencies and {len(notices)} license files")


if __name__ == "__main__":
    main()
