#!/usr/bin/env python3
"""Prueft, dass jede fremde GitHub-Aktion per vollem Commit-SHA gepinnt ist (Audit B4, 2026-12-09).
Ein Tag (`@v7`) oder Branch kann umgehaengt werden; im Job, der den Release-Keystore liest,
koennte eine so getauschte Aktion den Signier-Schluessel abgreifen. Lokale Aktionen (`./...`)
sind ausgenommen, ein Versionskommentar hinter dem SHA ist erlaubt (`@<sha> # v7.0.1`).
Aufruf: python3 tools/check_actions_pinned.py [<workflow.yml> ...]
        (ohne Argumente: alle .github/workflows/*.yml und *.yaml; Exit 0 = ok, 1 = Aktion per Tag)"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
WORKFLOWS = ROOT / ".github/workflows"

USES = re.compile(r"""^\s*(?:-\s*)?uses:\s*["']?([^\s#"']+)""")
SHA = re.compile(r"@[0-9a-f]{40}$")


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


def main(argv: list[str]) -> int:
    paths = [pathlib.Path(a) for a in argv] or sorted(
        list(WORKFLOWS.glob("*.yml")) + list(WORKFLOWS.glob("*.yaml"))
    )
    if not paths:
        print(f"ROT  keine Workflow-Dateien unter {WORKFLOWS}")
        return 1
    findings = []
    for path in paths:
        findings += check(path)
    for line in findings:
        print("ROT  " + line)
    if not findings:
        print(f"GRUEN  alle Aktionen per Commit-SHA gepinnt ({len(paths)} Workflow-Dateien)")
    return 1 if findings else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
