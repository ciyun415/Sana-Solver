import re
#!/usr/bin/env python3
"""手工解析 Maven 依賴（Gradle daemon 在沙盒跑不起來），下載 ML Kit AAR/JAR 到 deps/。"""
import os
import sys
import urllib.request
import xml.etree.ElementTree as ET

REPOS = [
    "https://dl.google.com/dl/android/maven2/",
    "https://repo.maven.apache.org/maven2/",
]
NS = {"m": "http://maven.apache.org/POM/4.0.0"}
ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "deps")
os.makedirs(ROOT, exist_ok=True)

resolved = {}  # (group, artifact) -> version


def version_key(v):
    parts = re.split(r"[.\-_]", v)
    key = []
    for p in parts:
        key.append((0, int(p), "") if p.isdigit() else (1, 0, p))
    return key


def fetch(url):
    req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read()


def try_fetch(path):
    for repo in REPOS:
        try:
            return fetch(repo + path)
        except Exception:
            continue
    return None


def pom_path(group, artifact, version):
    return f"{group.replace('.', '/')}/{artifact}/{version}/{artifact}-{version}.pom"


def resolve(group, artifact, version):
    key = (group, artifact)
    # 版本衝突取最高版（舊版先到先贏會造成 androidx/kotlin 版本偏舊、執行期缺類別）
    if key in resolved and version_key(resolved[key]) >= version_key(version):
        return
    resolved[key] = version
    data = try_fetch(pom_path(group, artifact, version))
    if data is None:
        print(f"WARN pom not found {group}:{artifact}:{version}", file=sys.stderr)
        return
    root = ET.fromstring(data)
    props = {}
    props_el = root.find("m:properties", NS)
    if props_el is not None:
        for child in props_el:
            tag = child.tag.split("}")[-1]
            props[tag] = child.text or ""

    def subst(v):
        if v and v.startswith("${") and v.endswith("}"):
            return props.get(v[2:-1], v)
        return v

    # dependencyManagement 版本對照
    managed = {}
    dm = root.find("m:dependencyManagement/m:dependencies", NS)
    if dm is not None:
        for dep in dm.findall("m:dependency", NS):
            g = subst(dep.findtext("m:groupId", "", NS))
            a = subst(dep.findtext("m:artifactId", "", NS))
            v = subst(dep.findtext("m:version", "", NS))
            managed[(g, a)] = v

    deps_el = root.find("m:dependencies", NS)
    if deps_el is None:
        return
    for dep in deps_el.findall("m:dependency", NS):
        g = subst(dep.findtext("m:groupId", "", NS))
        a = subst(dep.findtext("m:artifactId", "", NS))
        v = subst(dep.findtext("m:version", "", NS)) or managed.get((g, a), "")
        scope = dep.findtext("m:scope", "compile", NS)
        optional = dep.findtext("m:optional", "false", NS)
        dtype = dep.findtext("m:type", "jar", NS)
        if scope in ("test", "provided") or optional == "true":
            continue
        if not v or v.startswith("[") or v.startswith("("):
            # 版本範圍取下限
            v = v.strip("[(").split(",")[0] if v else ""
            if not v:
                print(f"WARN no version {g}:{a}", file=sys.stderr)
                continue
        if dtype == "pom":
            continue
        resolve(g, a, v)


def download(group, artifact, version):
    base = f"{group.replace('.', '/')}/{artifact}/{version}/{artifact}-{version}"
    for ext in ("aar", "jar"):
        data = try_fetch(f"{base}.{ext}")
        if data:
            path = os.path.join(ROOT, f"{artifact}-{version}.{ext}")
            with open(path, "wb") as f:
                f.write(data)
            print(f"{group}:{artifact}:{version} -> {os.path.basename(path)} ({len(data)} bytes)")
            return path
    print(f"ERROR cannot download {group}:{artifact}:{version}", file=sys.stderr)
    return None


if __name__ == "__main__":
    resolve("com.google.mlkit", "text-recognition", "16.0.1")
    resolve("com.google.mlkit", "text-recognition-chinese", "16.0.1")  # 珍寶彙總句中文 OCR
    # 註解類傳遞依賴（POM 常標 provided/optional 被跳過，但 dex 引用完整性需要）
    resolve("com.google.errorprone", "error_prone_annotations", "2.36.0")
    resolve("org.checkerframework", "checker-qual", "3.33.0")
    resolve("org.jspecify", "jspecify", "1.0.0")
    resolve("org.jspecify", "jspecify", "0.3.0")  # 舊 nullness 套件註解
    resolve("com.google.code.findbugs", "jsr305", "3.0.2")
    # 新版 androidx POM 以 BOM 管理版本、手動解析會漏掉這些，明確列根依賴
    resolve("androidx.lifecycle", "lifecycle-common", "2.5.1")
    resolve("androidx.lifecycle", "lifecycle-viewmodel", "2.5.1")
    resolve("androidx.lifecycle", "lifecycle-livedata-core", "2.5.1")
    resolve("androidx.emoji2", "emoji2", "1.2.0")
    resolve("androidx.arch.core", "core-common", "2.1.0")
    print(f"--- {len(resolved)} artifacts ---")
    failed = 0
    for (g, a), v in sorted(resolved.items()):
        if download(g, a, v) is None:
            failed += 1
    sys.exit(1 if failed else 0)
