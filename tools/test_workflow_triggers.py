"""Push-Trigger der Workflows: nur main (und Tags fuer den Signier-Job), damit ein Push auf einen
PR-Zweig nicht zusaetzlich zum pull_request-Lauf einen zweiten Lauf startet (Kompass 01a25bea-9702).
Aufruf: python3 -m unittest discover -s tools -p "test_*.py"  (oder: python3 -m pytest -q tools/)"""
import pathlib
import re
import unittest

WORKFLOWS = pathlib.Path(__file__).resolve().parent.parent / ".github" / "workflows"


def on_block(name: str) -> str:
    """Der Text des Top-Level-Schluessels `on:` bis zum naechsten Top-Level-Schluessel."""
    text = (WORKFLOWS / name).read_text(encoding="utf-8")
    m = re.search(r"^on:\n((?:[ #].*\n|\n)*)", text, re.MULTILINE)
    assert m, f"{name}: kein on:-Block"
    return m.group(1)


def sub_block(block: str, key: str) -> str | None:
    """Der eingerueckte Inhalt von `  <key>:` im on:-Block; '' wenn der Schluessel leer ist, None wenn er fehlt."""
    m = re.search(rf"^  {key}:[ \t]*(.*)\n((?:    .*\n|\n)*)", block, re.MULTILINE)
    if not m:
        return None
    lines = (m.group(1) + "\n" + m.group(2)).splitlines()
    return "\n".join(line for line in lines if not line.lstrip().startswith("#")).strip()


class SubBlockTest(unittest.TestCase):
    def test_comment_lines_do_not_count(self):
        block = "  push:\n    # branches: [main]\n    branches: [dev]\n  pull_request:\n    # nur ein Kommentar\n"
        self.assertEqual(sub_block(block, "push"), "branches: [dev]")
        self.assertEqual(sub_block(block, "pull_request"), "")


class PushOnlyOnMainTest(unittest.TestCase):
    def assert_push_main_only(self, name: str, tags: bool) -> None:
        push = sub_block(on_block(name), "push")
        self.assertIsNotNone(push, f"{name}: push-Trigger fehlt")
        self.assertRegex(push, r"branches:\s*\[\s*main\s*\]", f"{name}: push nicht auf main begrenzt")
        if tags:
            self.assertRegex(push, r"tags:\s*\[\s*'[^']+'", f"{name}: Tag-Pushes fehlen (Signier-Job)")

    def assert_pull_request_unfiltered(self, name: str) -> None:
        pr = sub_block(on_block(name), "pull_request")
        self.assertEqual(pr, "", f"{name}: pull_request muss ungefiltert bleiben (gestapelte PRs)")

    def test_build_push_only_main_and_tags(self):
        self.assert_push_main_only("build.yml", tags=True)
        self.assert_pull_request_unfiltered("build.yml")

    def test_secret_scan_push_only_main(self):
        self.assert_push_main_only("secret-scan.yml", tags=False)
        self.assert_pull_request_unfiltered("secret-scan.yml")


if __name__ == "__main__":
    unittest.main()
