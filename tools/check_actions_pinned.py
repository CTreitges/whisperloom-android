#!/usr/bin/env python3
"""Prueft, dass jede fremde GitHub-Aktion per vollem Commit-SHA gepinnt ist (Audit B4, 2026-12-09).
Ein Tag (`@v7`) oder Branch kann umgehaengt werden; im Job, der den Release-Keystore liest,
koennte eine so getauschte Aktion den Signier-Schluessel abgreifen. Lokale Aktionen (`./...`)
sind ausgenommen, ein Versionskommentar hinter dem SHA ist erlaubt (`@<sha> # v7.0.1`).

Mit `--secrets-job <job>` zusaetzlich die Job-Trennung (Audit B4 Teil 2): `secrets.` darf in
einem Workflow nur innerhalb dieses Jobs stehen (nicht in anderen Jobs, nicht im Workflow-Kopf),
und dieser Job nutzt nur GitHub-eigene Aktionen (`actions/*`). Ein Workflow ohne Secrets besteht.

Aufruf: python3 tools/check_actions_pinned.py [--secrets-job <job>] [<workflow.yml> ...]
        (ohne Dateien: alle .github/workflows/*.yml und *.yaml; Exit 0 = ok, 1 = Befund)"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
WORKFLOWS = ROOT / ".github/workflows"

USES = re.compile(r"""^\s*(?:-\s*)?uses:\s*["']?([^\s#"']+)""")
SHA = re.compile(r"@[0-9a-f]{40}$")
JOBS = re.compile(r"^jobs:\s*(#.*)?$")
# Job-Kopf: genau zwei Leerzeichen Einzug unter `jobs:` (Stil aller Workflows im Repo)
JOB = re.compile(r"^  ([A-Za-z0-9_-]+):\s*(#.*)?$")
TOP = re.compile(r"^[^\s#]")


def check(path: pathlib.Path) -> list[str]:
    bad = []
    secrets = []
    for no, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        m = USES.match(line)
        if m and not m.group(1).startswith("./") and not SHA.search(m.group(1)):
            bad.append(f"{path.name}:{no}: {m.group(1)} (nicht per SHA gepinnt)")
        if "secrets." in line:
            secrets.append(no)
    if bad and secrets:
        bad.append(f"{path.name}: derselbe Workflow liest Secrets in Zeile {', '.join(map(str, secrets))}")
    return bad


def job_of_lines(lines: list[str]) -> list[str | None]:
    """Je Zeile der Name des Jobs, in dem sie steht (None = ausserhalb von `jobs:`)."""
    owner: list[str | None] = []
    in_jobs = False
    job = None
    for line in lines:
        if JOBS.match(line):
            in_jobs, job = True, None
        elif TOP.match(line):
            in_jobs, job = False, None
        elif in_jobs and JOB.match(line):
            job = JOB.match(line).group(1)
        owner.append(job if in_jobs else None)
    return owner


def check_secrets_job(path: pathlib.Path, secrets_job: str) -> list[str]:
    lines = path.read_text(encoding="utf-8").splitlines()
    owner = job_of_lines(lines)
    bad = []
    reads_secrets = False
    for no, (line, job) in enumerate(zip(lines, owner), 1):
        if "secrets." in line:
            reads_secrets = True
            if job != secrets_job:
                where = f"Job {job}" if job else "Workflow-Kopf"
                bad.append(f"{path.name}:{no}: Secret ausserhalb von Job {secrets_job} ({where})")
        m = USES.match(line)
        if job == secrets_job and m and not m.group(1).startswith("actions/"):
            bad.append(f"{path.name}:{no}: {m.group(1)} im Job {secrets_job} (nur actions/* erlaubt)")
    if reads_secrets and secrets_job not in owner:
        bad.append(f"{path.name}: liest Secrets, hat aber keinen Job {secrets_job}")
    return bad


def main(argv: list[str]) -> int:
    secrets_job = None
    if argv[:1] == ["--secrets-job"]:
        if len(argv) < 2:
            print("ROT  --secrets-job braucht einen Job-Namen")
            return 1
        secrets_job, argv = argv[1], argv[2:]
    paths = [pathlib.Path(a) for a in argv] or sorted(
        list(WORKFLOWS.glob("*.yml")) + list(WORKFLOWS.glob("*.yaml"))
    )
    if not paths:
        print(f"ROT  keine Workflow-Dateien unter {WORKFLOWS}")
        return 1
    findings = []
    for path in paths:
        findings += check(path)
        if secrets_job:
            findings += check_secrets_job(path, secrets_job)
    for line in findings:
        print("ROT  " + line)
    if not findings:
        print(f"GRUEN  alle Aktionen per Commit-SHA gepinnt ({len(paths)} Workflow-Dateien)")
        if secrets_job:
            print(f"GRUEN  Secrets nur im Job {secrets_job}, dort nur actions/*")
    return 1 if findings else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
