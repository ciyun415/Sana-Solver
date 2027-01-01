#!/usr/bin/env python3
"""檢查 APK dex 引用類別完整性：type_ids 引用的 L...; 類別，
必須在 dex class_defs 有定義，或存在於 android.jar（framework）。
用法: check-dex.py <apk> <android.jar>
缺類別時 exit 1 並列出。"""
import struct
import sys
import zipfile


def parse_dex(data):
    assert data[:4] == b"dex\n", "not a dex"
    (string_ids_size, string_ids_off, type_ids_size, type_ids_off,
     proto_ids_size, proto_ids_off, field_ids_size, field_ids_off,
     method_ids_size, method_ids_off, class_defs_size, class_defs_off) = \
        struct.unpack_from("<12I", data, 0x38)

    def read_uleb(off):
        result = shift = 0
        while True:
            b = data[off]
            off += 1
            result |= (b & 0x7F) << shift
            if not b & 0x80:
                return result, off
            shift += 7

    strings = []
    for i in range(string_ids_size):
        (off,) = struct.unpack_from("<I", data, string_ids_off + i * 4)
        _, p = read_uleb(off)
        end = data.index(b"\x00", p)
        strings.append(data[p:end].decode("utf-8", "replace"))

    types = []
    for i in range(type_ids_size):
        (desc_idx,) = struct.unpack_from("<I", data, type_ids_off + i * 4)
        types.append(strings[desc_idx])

    defined = set()
    for i in range(class_defs_size):
        (class_idx,) = struct.unpack_from("<I", data, class_defs_off + i * 32)
        defined.add(types[class_idx])
    return types, defined


def main():
    apk, android_jar = sys.argv[1], sys.argv[2]
    framework = set()
    with zipfile.ZipFile(android_jar) as z:
        for name in z.namelist():
            if name.endswith(".class"):
                framework.add("L" + name[:-6] + ";")

    all_defined = set()
    all_referenced = set()
    with zipfile.ZipFile(apk) as z:
        dex_names = [n for n in z.namelist()
                     if n.startswith("classes") and n.endswith(".dex")]
        for name in sorted(dex_names):
            types, defined = parse_dex(z.read(name))
            all_defined |= defined
            all_referenced |= {t for t in types if t.startswith("L")}

    # Android runtime 內部類別（不在 android.jar stub，但裝置 runtime 有提供）
    runtime_internal = ("Ldalvik/annotation/", "Ljava/lang/instrument/",
                        "Lsun/misc/", "Llibcore/")
    missing = sorted(t for t in all_referenced
                     if t not in all_defined and t not in framework
                     and not t.startswith(runtime_internal))
    print(f"dex defined classes: {len(all_defined)}")
    print(f"referenced classes:  {len(all_referenced)}")
    for prefix in ("Lcom/google/android/datatransport/",
                   "Lcom/google/mlkit/vision/text/",
                   "Lcom/google/android/gms/common/",
                   "Lcom/google/android/gms/internal/mlkit_vision_text/"):
        n = sum(1 for t in all_defined if t.startswith(prefix))
        print(f"defined {prefix}*: {n}")
    if missing:
        print(f"\nMISSING {len(missing)} referenced-but-undefined classes:")
        for t in missing:
            print("  " + t)
        sys.exit(1)
    print("\nOK: all referenced classes defined in dex or framework")
    sys.exit(0)


if __name__ == "__main__":
    main()
