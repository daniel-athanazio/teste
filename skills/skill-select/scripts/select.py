#!/usr/bin/env python3
"""skill-select: deixa ativas só as skills que o projeto precisa."""
import fnmatch, json, os, re, shutil, signal, sys
if '--quiet' in sys.argv:
    sys.argv.remove('--quiet'); sys.stdout = open(os.devnull, 'w')
from pathlib import Path
hasattr(signal, 'SIGPIPE') and signal.signal(signal.SIGPIPE, signal.SIG_DFL)

HOME = Path.home() / ".claude"
SKILLS, POOL = HOME / "skills", HOME / "skills-disabled" / ".select"
CFG = json.loads((Path(__file__).resolve().parents[1] / "profiles.json").read_text(encoding='utf-8'))
SKIP = {".git", ".claude", "skills-disabled", "node_modules", ".venv", "venv", "dist", "build", "__pycache__", "vendor", "target"}
SRC = {".py", ".js", ".ts", ".tsx", ".jsx", ".go", ".rs", ".java", ".rb", ".php", ".cs", ".kt", ".swift", ".vue"}

def scan(root):
    names, nsrc = set(), 0
    for d, dirs, files in os.walk(root):
        depth = Path(d).relative_to(root).parts
        dirs[:] = [x for x in dirs if x not in SKIP] if len(depth) < 3 else []
        names.update(dirs); names.update(files)
        nsrc += sum(Path(f).suffix in SRC for f in files)
    if nsrc > 150:
        names.add("@big")
    return names

def wanted(root):
    names, want = scan(root), set(CFG["core"])
    for p in CFG["profiles"]:
        if any(fnmatch.filter(names, pat) for pat in p["if"]):
            want.update(p["use"])
    return want

def active():   return {p.name for p in SKILLS.iterdir() if (p / "SKILL.md").exists()}
def inactive(): return {p.name for p in POOL.iterdir() if p.is_dir()} if POOL.exists() else set()

def enable(names):
    for n in names & inactive():
        dst = SKILLS / n
        if not dst.exists():
            shutil.move(str(POOL / n), dst); print("+", n)

def apply(want):
    POOL.mkdir(parents=True, exist_ok=True)
    enable(want)
    for n in active() - want:
        if (POOL / n).exists():
            shutil.rmtree(POOL / n)  # cópia antiga; fica a mais nova
        shutil.move(str(SKILLS / n), POOL / n); print("-", n)

def need(text):
    words = set(re.findall(r"\w{3,}", text.lower()))
    def score(n):
        f = POOL / n / "SKILL.md"
        body = (n.replace("-", " ") + " " + f.read_text(encoding='utf-8')[:600]).lower()
        return sum(w in body for w in words)
    best = sorted(((score(n), n) for n in inactive()), reverse=True)
    pick = {n for s, n in best[:3] if s > 0}
    enable(pick) if pick else print("nenhuma skill inativa combina com:", text)

def log(a):
    import time
    with open(HOME / "skill-select.log", "a", encoding="utf-8") as f:
        f.write(f"{time.strftime('%Y-%m-%d %H:%M:%S')} {' '.join(a) or 'auto'} "
                f"dir={os.environ.get('CLAUDE_PROJECT_DIR', os.getcwd())} ativas={len(active())}\n")

def main(a):
    if not a:              apply(wanted(Path(os.environ.get("CLAUDE_PROJECT_DIR", os.getcwd()))))
    elif a[0] == "--need": need(" ".join(a[1:]))
    elif a[0] == "--all":  enable(inactive())
    if not a or a[0] in ("--show",):
        print("ativas:", ", ".join(sorted(active())))
        print("inativas:", len(inactive()))
main(sys.argv[1:]); log(sys.argv[1:])
