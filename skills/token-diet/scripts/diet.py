#!/usr/bin/env python3
"""token-diet: relatório/aplicação de corte de tokens nas skills."""
import os, re, shutil, sys
if '--quiet' in sys.argv:
    sys.argv.remove('--quiet'); sys.stdout = open(os.devnull, 'w')
from pathlib import Path

HOME = Path.home() / ".claude"
SKILLS, OFF = HOME / "skills", HOME / "skills-disabled"
BAK = OFF / ".desc-backup"
ME = Path(__file__).resolve().parents[1]
MAX = 250
FM = re.compile(r"\A---\n(.*?)\n---\n", re.S)
DESC = re.compile(r"^description:\s*(.*?)(?=^\w[\w-]*:|\Z)", re.S | re.M)

def desc_of(text):
    fm = FM.match(text)
    m = fm and DESC.search(fm.group(1))
    d = re.sub(r"^[>|][+-]?\s*", "", m.group(1).strip()) if m else ""
    return d.strip('"\''), fm, m

def shorten(d):
    d = " ".join(d.split())
    if len(d) <= MAX:
        return d
    cut = d[:MAX]
    end = max(cut.rfind(". "), cut.rfind("; "))
    return (cut[:end + 1] if end > 80 else cut.rsplit(" ", 1)[0] + "…").strip()

def skills():
    return sorted(p for p in SKILLS.iterdir() if (p / "SKILL.md").is_file() and p != ME)

def to_disable():
    names = {l.strip() for l in (ME / "disable.txt").read_text(encoding='utf-8').splitlines()
             if l.strip() and not l.startswith("#")}
    return [p for p in skills() if p.name in names]

def report():
    rows = [(len(desc_of((p / "SKILL.md").read_text(encoding='utf-8'))[0]), p.name) for p in skills()]
    total = sum(r[0] for r in rows)
    print(f"{len(rows)} skills, descrições = {total} chars (~{total // 4} tokens/turno)")
    long = [r for r in rows if r[0] > MAX]
    saved = sum(r[0] - MAX for r in long)
    print(f"{len(long)} descrições > {MAX} chars; corte economiza ~{saved // 4} tokens")
    for n, name in sorted(long, reverse=True)[:15]:
        print(f"  {n:5} {name}")
    dis = to_disable()
    print("A desativar (disable.txt):", ", ".join(p.name for p in dis) or "nenhuma")

def apply():
    OFF.mkdir(exist_ok=True); BAK.mkdir(exist_ok=True)
    for p in to_disable():
        shutil.move(str(p), OFF / p.name); print("desativada:", p.name)
    for p in skills():
        f = p / "SKILL.md"; text = f.read_text(encoding='utf-8')
        d, fm, m = desc_of(text)
        if not m or len(d) <= MAX:
            continue
        if not (BAK / f"{p.name}.md").exists():
            shutil.copy(f, BAK / f"{p.name}.md")
        s, e = fm.start(1) + m.start(1), fm.start(1) + m.end(1)
        new = shorten(d).replace('"', "'")
        f.write_text(text[:s] + f'"{new}"\n' + text[e:], encoding='utf-8')
        print(f"encurtada: {p.name} ({len(d)} -> {len(new)})")

def restore():
    if not OFF.exists():
        return print("nada a restaurar")
    for b in BAK.glob("*.md"):
        dst = SKILLS / b.stem / "SKILL.md"
        if dst.parent.exists():
            shutil.copy(b, dst); print("descrição restaurada:", b.stem)
        b.unlink()
    for p in OFF.iterdir():
        if p.is_dir() and not p.name.startswith("."):
            shutil.move(str(p), SKILLS / p.name); print("reativada:", p.name)

import signal; hasattr(signal, 'SIGPIPE') and signal.signal(signal.SIGPIPE, signal.SIG_DFL)
{"--apply": apply, "--restore": restore}.get(sys.argv[1] if len(sys.argv) > 1 else "", report)()
