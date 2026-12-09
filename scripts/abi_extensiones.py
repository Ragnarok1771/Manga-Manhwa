#!/usr/bin/env python3
"""
Comprueba que la compilación release de Shiori conserva intacta la API que usan las extensiones.

Las extensiones (compatibles con Mihon) se cargan en tiempo de ejecución y heredan o llaman a clases
de las bibliotecas que van dentro de Shiori: Kotlin, corrutinas, kotlinx.serialization, OkHttp, Okio,
Jsoup, RxJava, Injekt, QuickJS, androidx.preference y la API de Mihon. Si R8 cambia esas clases (las
quita, sella un método con "final", cambia un modificador...), una extensión compilada con la
biblioteca original falla al cargarse en Android (LinkageError) aunque la app funcione bien.

Por eso este script compara, clase por clase y miembro por miembro, las clases originales (los JAR
de las dependencias y las clases de la API de Mihon sin optimizar) con las del APK final (DEX):

* la clase pública sigue existiendo y no se ha vuelto final, abstracta ni interfaz (o lo contrario);
* cada método y campo público o protegido sigue existiendo con la misma firma (nombre y descriptor);
* no ha cambiado de estático a de instancia (ni al revés);
* no se ha vuelto final (no se podría sobrescribir) ni abstracto;
* no ha perdido visibilidad (público sigue público; protegido, protegido o público).

Uso:
  abi_extensiones.py --apk app-release.apk --classes <dir> --libs <lista.txt> [--report <txt>]

Sale con código 1 si encuentra alguna incompatibilidad.
"""
import argparse
import io
import struct
import sys
import zipfile

# Paquetes que las extensiones usan directamente (los mismos que protegen las reglas de proguard-rules.pro).
SHARED = (
    "eu/kanade/tachiyomi/",
    "tachiyomi/core/",
    "mihon/core/",
    "androidx/preference/",
    "kotlin/",
    "kotlinx/coroutines/",
    "kotlinx/serialization/",
    "okhttp3/",
    "okio/",
    "org/jsoup/",
    "rx/",
    "app/cash/quickjs/",
    "uy/kohesive/injekt/",
    "com/squareup/zstd/",
)
# La API de Mihon sale del código de la propia app (no de un JAR).
APP_SHARED = ("eu/kanade/tachiyomi/", "tachiyomi/core/", "mihon/core/")

ACC_PUBLIC, ACC_PRIVATE, ACC_PROTECTED = 0x1, 0x2, 0x4
ACC_STATIC, ACC_FINAL = 0x8, 0x10
ACC_INTERFACE, ACC_ABSTRACT, ACC_SYNTHETIC = 0x200, 0x400, 0x1000


def shared(name):
    return name.startswith(SHARED)


# ---------------------------------------------------------------- archivos .class

def read_class(data):
    """(nombre, flags, {(nombre, descriptor): flags} de métodos, ídem de campos)."""
    if data[:4] != b"\xca\xfe\xba\xbe":
        return None
    pos = 8
    count = struct.unpack_from(">H", data, pos)[0]
    pos += 2
    utf8, classes = {}, {}
    i = 1
    while i < count:
        tag = data[pos]
        pos += 1
        if tag == 1:
            length = struct.unpack_from(">H", data, pos)[0]
            utf8[i] = data[pos + 2:pos + 2 + length].decode("utf-8", "replace")
            pos += 2 + length
        elif tag == 7:
            classes[i] = struct.unpack_from(">H", data, pos)[0]
            pos += 2
        elif tag in (8, 16, 19, 20):
            pos += 2
        elif tag == 15:
            pos += 3
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18):
            pos += 4
        elif tag in (5, 6):
            pos += 8
            i += 1
        else:
            raise ValueError("constante desconocida %d" % tag)
        i += 1
    flags, this = struct.unpack_from(">HH", data, pos)
    pos += 6
    n = struct.unpack_from(">H", data, pos)[0]
    pos += 2 + 2 * n

    def members(pos):
        out = {}
        n = struct.unpack_from(">H", data, pos)[0]
        pos += 2
        for _ in range(n):
            acc, name, desc, attrs = struct.unpack_from(">HHHH", data, pos)
            pos += 8
            for _ in range(attrs):
                length = struct.unpack_from(">I", data, pos + 2)[0]
                pos += 6 + length
            out[(utf8[name], utf8[desc])] = acc
        return out, pos

    fields, pos = members(pos)
    methods, pos = members(pos)
    return utf8[classes[this]], flags, methods, fields


def originals(libs, classes_dir):
    found = {}

    def add(raw):
        parsed = read_class(raw)
        if parsed and shared(parsed[0]):
            found.setdefault(parsed[0], parsed)

    import os
    for root, _, files in os.walk(classes_dir):
        for f in files:
            if f.endswith(".class"):
                path = os.path.join(root, f)
                rel = os.path.relpath(path, classes_dir).replace(os.sep, "/")
                if rel.startswith(APP_SHARED):
                    with open(path, "rb") as fh:
                        add(fh.read())
    for jar in libs:
        with zipfile.ZipFile(jar) as z:
            for entry in z.namelist():
                if entry.endswith(".class") and not entry.startswith("META-INF/") and shared(entry):
                    add(z.read(entry))
    return found


# ---------------------------------------------------------------- DEX

def uleb(data, pos):
    result = shift = 0
    while True:
        b = data[pos]
        pos += 1
        result |= (b & 0x7F) << shift
        if b < 0x80:
            return result, pos
        shift += 7


def read_dex(data, out):
    (string_ids_size, string_ids_off, type_ids_size, type_ids_off, proto_ids_size, proto_ids_off,
     field_ids_size, field_ids_off, method_ids_size, method_ids_off, class_defs_size, class_defs_off) = \
        struct.unpack_from("<12I", data, 0x38)

    def string(i):
        off = struct.unpack_from("<I", data, string_ids_off + 4 * i)[0]
        _, pos = uleb(data, off)
        end = data.index(b"\x00", pos)
        return data[pos:end].decode("utf-8", "replace")

    strings = {}

    def s(i):
        if i not in strings:
            strings[i] = string(i)
        return strings[i]

    def type_name(i):
        return s(struct.unpack_from("<I", data, type_ids_off + 4 * i)[0])

    def proto(i):
        _, ret, params_off = struct.unpack_from("<III", data, proto_ids_off + 12 * i)
        params = ""
        if params_off:
            n = struct.unpack_from("<I", data, params_off)[0]
            params = "".join(type_name(struct.unpack_from("<H", data, params_off + 4 + 2 * k)[0]) for k in range(n))
        return "(%s)%s" % (params, type_name(ret))

    for c in range(class_defs_size):
        class_idx, flags, _, _, _, _, data_off, _ = struct.unpack_from("<8I", data, class_defs_off + 32 * c)
        desc = type_name(class_idx)
        name = desc[1:-1]
        if not shared(name):
            continue
        methods, fields = {}, {}
        if data_off:
            pos = data_off
            sf, pos = uleb(data, pos)
            inf, pos = uleb(data, pos)
            dm, pos = uleb(data, pos)
            vm, pos = uleb(data, pos)
            idx = 0
            for k in range(sf + inf):
                if k == sf:
                    idx = 0
                diff, pos = uleb(data, pos)
                acc, pos = uleb(data, pos)
                idx += diff
                _, type_idx, name_idx = struct.unpack_from("<HHI", data, field_ids_off + 8 * idx)
                fields[(s(name_idx), type_name(type_idx))] = acc
            idx = 0
            for k in range(dm + vm):
                if k == dm:
                    idx = 0
                diff, pos = uleb(data, pos)
                acc, pos = uleb(data, pos)
                _, pos = uleb(data, pos)
                idx += diff
                _, proto_idx, name_idx = struct.unpack_from("<HHI", data, method_ids_off + 8 * idx)
                methods[(s(name_idx), proto(proto_idx))] = acc & 0xFFFF
        out[name] = (name, flags, methods, fields)


def release(apk):
    out = {}
    with zipfile.ZipFile(apk) as z:
        for entry in z.namelist():
            if entry.startswith("classes") and entry.endswith(".dex"):
                read_dex(z.read(entry), out)
    return out


# ---------------------------------------------------------------- comparación

def visible(flags):
    return flags & (ACC_PUBLIC | ACC_PROTECTED)


def weaker(orig, new):
    if orig & ACC_PUBLIC:
        return not new & ACC_PUBLIC
    return not new & (ACC_PUBLIC | ACC_PROTECTED)


def compare(before, after):
    problems, checked_members = [], 0
    for name, (_, cflags, methods, fields) in sorted(before.items()):
        if not cflags & ACC_PUBLIC:
            continue
        dotted = name.replace("/", ".")
        got = after.get(name)
        if got is None:
            problems.append("%s: la clase falta en el APK" % dotted)
            continue
        _, nflags, nmethods, nfields = got
        if nflags & ACC_FINAL and not cflags & ACC_FINAL:
            problems.append("%s: la clase se volvió final (no se puede heredar)" % dotted)
        for bit, label in ((ACC_INTERFACE, "interfaz"), (ACC_ABSTRACT, "abstracta")):
            if (nflags & bit) != (cflags & bit):
                problems.append("%s: cambió si es %s" % (dotted, label))
        if not nflags & ACC_PUBLIC:
            problems.append("%s: la clase dejó de ser pública" % dotted)
        for kind, old, new in (("método", methods, nmethods), ("campo", fields, nfields)):
            for (mname, mdesc), mflags in old.items():
                if not visible(mflags):
                    continue
                checked_members += 1
                where = "%s.%s%s" % (dotted, mname, mdesc if kind == "método" else ":" + mdesc)
                nf = new.get((mname, mdesc))
                if nf is None:
                    problems.append("%s: el %s falta en el APK" % (where, kind))
                    continue
                if weaker(mflags, nf):
                    problems.append("%s: el %s perdió visibilidad" % (where, kind))
                if (nf & ACC_STATIC) != (mflags & ACC_STATIC):
                    problems.append("%s: el %s cambió entre estático y de instancia" % (where, kind))
                if nf & ACC_FINAL and not mflags & ACC_FINAL and not cflags & ACC_FINAL:
                    problems.append("%s: el %s se volvió final (no se puede sobrescribir)" % (where, kind))
                if kind == "método" and nf & ACC_ABSTRACT and not mflags & ACC_ABSTRACT:
                    problems.append("%s: el método se volvió abstracto" % where)
    return problems, checked_members


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--apk", required=True)
    parser.add_argument("--classes", required=True, help="clases sin optimizar de la app (API de Mihon)")
    parser.add_argument("--libs", required=True, help="archivo con un JAR de dependencia por línea")
    parser.add_argument("--report")
    args = parser.parse_args()

    with open(args.libs) as fh:
        libs = [line.strip() for line in fh if line.strip().endswith(".jar")]
    before = originals(libs, args.classes)
    after = release(args.apk)
    problems, members = compare(before, after)
    public = sum(1 for c in before.values() if c[1] & ACC_PUBLIC)

    report = io.StringIO()
    report.write("API compartida con las extensiones: %d clases públicas y %d miembros comprobados.\n" % (public, members))
    if problems:
        report.write("INCOMPATIBLE: %d diferencias con las bibliotecas originales.\n" % len(problems))
        for p in problems:
            report.write("  - %s\n" % p)
    else:
        report.write("Correcto: el APK conserva la API original (clases, firmas, modificadores y herencia).\n")
    text = report.getvalue()
    if args.report:
        with open(args.report, "w") as fh:
            fh.write(text)
    sys.stdout.write(text if len(problems) <= 60 else "\n".join(text.splitlines()[:62]) + "\n  ...\n")
    if public == 0:
        sys.stderr.write("No se encontró ninguna clase compartida: revisa las rutas.\n")
        return 2
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
