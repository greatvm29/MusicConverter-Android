#!/usr/bin/env python3
"""Static checks for the Kotlin sources (no Kotlin compiler available offline)."""
import re, sys, glob, os

ROOT = sys.argv[1]
KT = sorted(glob.glob(f"{ROOT}/*.kt"))
JV = sorted(glob.glob(f"{ROOT}/core/*.java"))
errors, warns = [], []
def err(f, msg): errors.append(f"{os.path.basename(f)}: {msg}")
def warn(f, msg): warns.append(f"{os.path.basename(f)}: {msg}")

def strip(src):
    """remove comments + string contents (keeps positions roughly) so brace/paren logic is safe"""
    out, i, n = [], 0, len(src)
    while i < n:
        c = src[i]
        if src.startswith("//", i):
            j = src.find("\n", i); j = n if j < 0 else j; out.append(" " * (j - i)); i = j
        elif src.startswith("/*", i):
            j = src.find("*/", i); j = n if j < 0 else j + 2; out.append(re.sub(r"[^\n]", " ", src[i:j])); i = j
        elif src.startswith('"""', i):
            j = src.find('"""', i + 3); j = n if j < 0 else j + 3; out.append('""' + re.sub(r"[^\n]", " ", src[i + 2:j - 0])[:0] + " " * (j - i - 2)); i = j
        elif c == '"':
            j = i + 1
            while j < n and src[j] != '"':
                j += 2 if src[j] == "\\" else 1
            j += 1
            # keep ${...} expressions visible? replace string by "" of same length
            out.append('"' + " " * (j - i - 2) + '"'); i = j
        elif c == "'":
            j = i + 1
            while j < n and src[j] != "'":
                j += 2 if src[j] == "\\" else 1
            j += 1
            out.append("'" + " " * (j - i - 2) + "'"); i = j
        else:
            out.append(c); i += 1
    return "".join(out)

raw = {f: open(f, encoding="utf-8").read() for f in KT}
clean = {f: strip(raw[f]) for f in KT}
jraw = {f: open(f, encoding="utf-8").read() for f in JV}

def match_paren(s, i, o="(", c=")"):
    d = 0
    for j in range(i, len(s)):
        if s[j] == o: d += 1
        elif s[j] == c:
            d -= 1
            if d == 0: return j
    return -1

def split_top(s):
    parts, d, cur = [], 0, ""
    for ch in s:
        if ch in "([{<" and ch != "<": d += 1
        if ch in "([{": d += 1 if False else 0
    # simple version tracking ([{ only
    parts, d, cur = [], 0, ""
    for ch in s:
        if ch in "([{": d += 1
        elif ch in ")]}": d -= 1
        if ch == "," and d == 0: parts.append(cur); cur = ""
        else: cur += ch
    if cur.strip(): parts.append(cur)
    return [p.strip() for p in parts if p.strip()]

# ---------------------------------------------------------------- declarations
enums = {}         # name -> [constants]
for f in KT:
    for m in re.finditer(r"enum class (\w+)\s*(?:\([^)]*\))?\s*\{", clean[f]):
        end = match_paren(clean[f], m.end() - 1, "{", "}")
        body = clean[f][m.end():end]
        head = body.split(";")[0]
        consts = [re.match(r"\s*(\w+)", p).group(1) for p in split_top(head) if re.match(r"\s*(\w+)", p)]
        enums[m.group(1)] = consts

dataclasses = {}   # name -> [(field, hasDefault)]
for f in KT:
    for m in re.finditer(r"(?<!enum )(?:data )?class (\w+)\s*\(", clean[f]):
        end = match_paren(clean[f], m.end() - 1)
        fields = []
        for p in split_top(clean[f][m.end():end]):
            nm = re.match(r"(?:val|var)\s+(\w+)", p)
            if nm: fields.append((nm.group(1), "=" in p))
        dataclasses[m.group(1)] = fields
all_fields = {n for v in dataclasses.values() for n, _ in v}

objects = {}       # object name -> {fun: [(params)]}
for f in KT:
    for m in re.finditer(r"\bobject (\w+)\s*\{", clean[f]):
        end = match_paren(clean[f], m.end() - 1, "{", "}")
        body = clean[f][m.end():end]
        funs = {}
        for fm in re.finditer(r"\bfun\s+(?:<[^>]*>\s*)?(?:\w+\.)?(\w+)\s*\(", body):
            pe = match_paren(body, fm.end() - 1)
            params = []
            for p in split_top(body[fm.end():pe]):
                nm = re.match(r"(\w+)\s*:", p)
                if nm: params.append((nm.group(1), "=" in p))
            funs[fm.group(1)] = params
        # nested classes / consts / vals count as members too
        members = set(funs) | set(re.findall(r"\b(?:val|var|const val)\s+(\w+)", body)) | set(re.findall(r"\bclass\s+(\w+)", body))
        objects[m.group(1)] = (funs, members)

# top-level / class-level funs for Composables etc. (for named-arg checks)
toplevel = {}
for f in KT:
    for fm in re.finditer(r"^(?:private\s+)?fun\s+(\w+)\s*\(", clean[f], re.M):
        pe = match_paren(clean[f], fm.end() - 1)
        params = []
        for p in split_top(clean[f][fm.end():pe]):
            nm = re.match(r"(\w+)\s*:", p)
            if nm: params.append((nm.group(1), "=" in p))
        toplevel[fm.group(1)] = params

# java classes
jclasses = {}
for f in JV:
    cls = os.path.basename(f)[:-5]
    src = jraw[f]
    statics = set(re.findall(r"public static (?:final )?[\w<>\[\], .]+?\s+(\w+)\s*\(", src))
    statics |= set(re.findall(r"public static final [\w<>\[\]]+ (\w+)\s*=", src))
    nested = {}
    for nm in re.finditer(r"public static final class (\w+)", src):
        body_start = src.find("{", nm.end()); end = match_paren(src, body_start, "{", "}")
        body = src[body_start:end]
        fields = set(re.findall(r"public (?:final )?[\w<>\[\]]+ (\w+)\s*(?:=|;)", body))
        nested[nm.group(1)] = fields
    jclasses[cls] = (statics, nested)
jfields_all = {n for c in jclasses.values() for fs in c[1].values() for n in fs}

# ---------------------------------------------------------------- A. when exhaustiveness
def check_when():
    for f in KT:
        s = clean[f]
        for m in re.finditer(r"\bwhen\b\s*(\([^)]*\))?\s*\{", s):
            end = match_paren(s, m.end() - 1, "{", "}")
            body = s[m.end():end]
            used = {}
            for em in re.finditer(r"\b(\w+)\.([A-Z_][A-Z0-9_]*)\b\s*(?:,|->)", body):
                if em.group(1) in enums: used.setdefault(em.group(1), set()).add(em.group(2))
            has_else = re.search(r"(^|\n)\s*else\s*->", body) is not None
            for en, cs in used.items():
                missing = set(enums[en]) - cs
                if missing and not has_else:
                    err(f, f"'when' over {en} is NOT exhaustive: missing {sorted(missing)} and has no else")
            line = s[:m.start()].count("\n") + 1
            if not used:
                subj = (m.group(1) or "").strip()
                warn(f, f"line {line}: when{subj} (non-enum) - verify it has an else branch" if not has_else else "")
check_when()
warns[:] = [w for w in warns if not w.endswith(": ")]

# ---------------------------------------------------------------- B/C/E. calls into project objects
def call_args(s, idx):
    """given index of '(' return (args list, text after closing paren)"""
    e = match_paren(s, idx)
    return split_top(s[idx + 1:e]), s[e + 1:e + 40]

def check_call(f, name, params, args, after, where):
    named = []
    pos = 0
    for a in args:
        m = re.match(r"(\w+)\s*=(?!=)", a)
        if m: named.append(m.group(1))
        else: pos += 1
    pnames = [p for p, _ in params]
    for n in named:
        if n not in pnames:
            err(f, f"{where}: call to {name}() uses unknown named argument '{n}' (params: {pnames})")
    trailing = 1 if re.match(r"\s*\{", after) else 0
    provided = pos + len(named) + trailing
    required = sum(1 for _, d in params if not d)
    if provided > len(params):
        err(f, f"{where}: call to {name}() passes {provided} args but it takes at most {len(params)}")
    # required positional coverage
    covered = set(pnames[:pos]) | set(named)
    if trailing and pnames: covered.add(pnames[-1])
    missing = [p for p, d in params if not d and p not in covered]
    if missing:
        err(f, f"{where}: call to {name}() is missing required argument(s) {missing}")

def check_calls():
    for f in KT:
        s = clean[f]
        for oname, (funs, members) in objects.items():
            for m in re.finditer(r"\b" + oname + r"\.(\w+)\s*(\()?", s):
                mem = m.group(1)
                line = s[:m.start()].count("\n") + 1
                if mem not in members and mem not in funs:
                    # allow generic Kotlin members of objects
                    if mem not in ("let", "also", "apply", "run", "javaClass"):
                        err(f, f"line {line}: {oname}.{mem} does not exist")
                if m.group(2) and mem in funs:
                    args, after = call_args(s, m.end() - 1)
                    check_call(f, f"{oname}.{mem}", funs[mem], args, after, f"line {line}")
        # constructors of data classes
        for dname, fields in dataclasses.items():
            for m in re.finditer(r"(?<![\w.])" + dname + r"\s*\(", s):
                line = s[:m.start()].count("\n") + 1
                if re.search(r"(data class|class)\s+$", s[max(0, m.start() - 12):m.start()]): continue
                args, after = call_args(s, m.end() - 1)
                check_call(f, dname, fields, args, after, f"line {line}")
        # .copy( named args
        for m in re.finditer(r"\.copy\s*\(", s):
            line = s[:m.start()].count("\n") + 1
            args, _ = call_args(s, m.end() - 1)
            for a in args:
                nm = re.match(r"(\w+)\s*=(?!=)", a)
                if nm and nm.group(1) not in all_fields:
                    err(f, f"line {line}: .copy({nm.group(1)} = ...) - no data class has a field named '{nm.group(1)}'")
        # top-level / private composable & helper calls
        for fn, params in toplevel.items():
            for m in re.finditer(r"(?<![\w.])" + fn + r"\s*\(", s):
                if re.search(r"fun\s+$", s[max(0, m.start() - 6):m.start()]): continue
                line = s[:m.start()].count("\n") + 1
                args, after = call_args(s, m.end() - 1)
                check_call(f, fn, params, args, after, f"line {line}")
check_calls()

# ---------------------------------------------------------------- Kotlin <-> Java interop
def check_java_interop():
    for f in KT:
        s = clean[f]
        for jc, (statics, nested) in jclasses.items():
            for m in re.finditer(r"\b" + jc + r"\.(\w+)", s):
                mem = m.group(1)
                if mem not in statics and mem not in nested:
                    err(f, f"line {s[:m.start()].count(chr(10))+1}: Java {jc}.{mem} does not exist")
            for m in re.finditer(r"\b" + jc + r"\.(\w+)\s*\(", s):
                pass
        # java field names used via obj.field on Java result objects: check names are real
        for fld in ("accepted", "titleSim", "artistSim", "durationDiff", "synced", "durationSeconds",
                    "instrumental", "plain", "track", "coverJpeg", "albumArtist", "lyricsLanguage", "lyrics"):
            pass
    # imports of core classes exist
    for f in KT:
        for m in re.finditer(r"import com\.musicconverter\.app\.core\.(\w+)", raw[f]):
            if m.group(1) not in jclasses:
                err(f, f"imports core.{m.group(1)} but no such Java class")
check_java_interop()

# ---------------------------------------------------------------- imports
KOTLIN_BUILTIN = set("""String Int Long Float Double Boolean Byte Char Unit Any Nothing Pair List Map Set MutableList MutableSet
ArrayList HashMap HashSet Exception Throwable IllegalStateException IllegalArgumentException Regex Result Array ByteArray
IntArray Iterable Sequence Comparable CharSequence Number Triple StringBuilder RuntimeException Error Class
Void Thread Math System Character Locale Charsets Charset OptIn Composable Suppress JvmStatic Volatile""".split())
ANDROID_AUTO = set()
def check_imports():
    own = {os.path.basename(f)[:-3] for f in KT}
    declared = set(enums) | set(dataclasses) | set(objects) | set(toplevel)
    for g in KT: declared |= set(re.findall(r"\bclass\s+(\w+)", clean[g]))
    for f in KT:
        s = clean[f]
        imported = set()
        for m in re.finditer(r"^import\s+([\w.]+)(?:\s+as\s+(\w+))?", raw[f], re.M):
            imported.add(m.group(2) or m.group(1).split(".")[-1])
        local = set(re.findall(r"\b(?:class|object|interface|enum class|typealias)\s+(\w+)", s))
        local |= set(re.findall(r"\bfun\s+(?:\w+\.)?(\w+)", s))
        known = imported | local | (declared - set(jclasses)) | KOTLIN_BUILTIN
        # class-ish identifiers: Capitalized followed by . or ( or < or ::
        used = {u for u in re.findall(r"(?<![\w.@])([A-Z][A-Za-z0-9]*[a-z][A-Za-z0-9]*)\b", s)}
        # drop identifiers that are enum constants / members accessed bare
        used -= {c for cs in enums.values() for c in cs}
        used -= set(re.findall(r"\b(?:val|var)\s+([A-Z]\w*)", s))
        # generic type params and annotations
        used -= {"T", "R", "E", "K", "V"}
        for u in sorted(used - known):
            err(f, f"identifier '{u}' is used but not imported or declared (missing import?)")
        # unused-name sanity: imports that are never used are fine (warning only)
        for imp in sorted(imported - {"getValue", "setValue", "provideDelegate"}):
            body = re.sub(r"^import .*$", "", raw[f], flags=re.M)
            if not re.search(r"\b" + re.escape(imp) + r"\b", body):
                warn(f, f"unused import {imp}")
check_imports()

# ---------------------------------------------------------------- known Kotlin pitfalls
def check_pitfalls():
    for f in KT:
        s = clean[f]
        for m in re.finditer(r"catch\s*\(\s*_\s*:", s):
            err(f, f"line {s[:m.start()].count(chr(10))+1}: 'catch (_: ...)' not allowed in this Kotlin version")
        for m in re.finditer(r"\breturn@(\w+)", s):
            lab = m.group(1)
            ok = {"withContext","forEach","mapNotNull","launch","update","let","also","apply","run","map","filter","lazy","use"}
            if lab not in ok: warn(f, f"line {s[:m.start()].count(chr(10))+1}: return@{lab} - verify label")
        # Java 9+ / newer Kotlin stdlib calls that break older toolchains
        for api in (r"\.toList\(\)\s*\.let", r"\bbuildList\b", r"\.removeLast\(\)", r"\.removeFirst\(\)"):
            if re.search(api, s): warn(f, f"uses {api} - verify availability")
        # unmatched braces
        for a, b in ("()", "{}", "[]"):
            if s.count(a) != s.count(b): err(f, f"unbalanced {a}{b}: {s.count(a)} vs {s.count(b)}")
        # 'if' used as expression without else (common compile error): "= if (...) x" with no else within 3 lines
        for m in re.finditer(r"(=|return)\s+if\s*\(", s):
            end = match_paren(s, s.find("(", m.start()))
            tail = s[end + 1:end + 600]
            depth_ok = re.search(r"\belse\b", tail)
            if not depth_ok:
                warn(f, f"line {s[:m.start()].count(chr(10))+1}: 'if' used as expression - verify it has an else")
check_pitfalls()

# ---------------------------------------------------------------- ConversionService referencing
for f in KT:
    pass

print("enums:", {k: v for k, v in enums.items()})
print("data classes:", {k: [n for n, _ in v] for k, v in dataclasses.items()})
print("objects:", {k: sorted(v[0]) for k, v in objects.items()})
print("java classes:", {k: sorted(v[0]) + ['{'+','.join(sorted(v[1]))+'}'] for k, v in jclasses.items()})
print()
for w in warns: print("WARN ", w)
for e in errors: print("ERROR", e)
print(f"\n{len(errors)} error(s), {len(warns)} warning(s) across {len(KT)} Kotlin + {len(JV)} Java files")
sys.exit(1 if errors else 0)
