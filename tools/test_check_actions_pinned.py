"""Tests fuer tools/check_actions_pinned.py.
Aufruf: python3 -m unittest discover -s tools -p "test_*.py"  (oder: python3 -m pytest -q tools/)"""
import contextlib
import io
import pathlib
import sys
import tempfile
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import check_actions_pinned as cap  # noqa: E402

SHA = "3d3c42e5aac5ba805825da76410c181273ba90b1"


class CheckActionsPinnedTest(unittest.TestCase):
    def run_on(self, text: str) -> tuple[int, str]:
        with tempfile.TemporaryDirectory() as tmp:
            wf = pathlib.Path(tmp) / "wf.yml"
            wf.write_text(text, encoding="utf-8")
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                code = cap.main([str(wf)])
        return code, out.getvalue()

    def test_pinned_by_sha_passes(self):
        code, out = self.run_on(f"steps:\n  - uses: actions/checkout@{SHA}\n")
        self.assertEqual(code, 0, out)
        self.assertIn("GRUEN", out)

    def test_version_comment_after_sha_is_allowed(self):
        code, out = self.run_on(
            f"steps:\n  - uses: actions/checkout@{SHA} # v7.0.1\n"
            f"  - name: x\n    uses: 'gradle/actions/setup-gradle@{SHA}'  # v5\n"
        )
        self.assertEqual(code, 0, out)

    def test_tag_fails(self):
        code, out = self.run_on("steps:\n  - uses: actions/checkout@v7\n")
        self.assertEqual(code, 1)
        self.assertIn("wf.yml:2: actions/checkout@v7", out)

    def test_tag_with_sha_in_comment_still_fails(self):
        code, out = self.run_on(f"steps:\n  - uses: actions/checkout@v7 # {SHA}\n")
        self.assertEqual(code, 1, out)

    def test_short_sha_and_subpath_tag_fail(self):
        code, out = self.run_on(
            "steps:\n  - uses: actions/checkout@3d3c42e\n"
            "  - uses: gradle/actions/setup-gradle@v5\n"
        )
        self.assertEqual(code, 1)
        self.assertIn("actions/checkout@3d3c42e", out)
        self.assertIn("gradle/actions/setup-gradle@v5", out)

    def test_local_action_is_ignored(self):
        code, out = self.run_on("steps:\n  - uses: ./.github/actions/own\n")
        self.assertEqual(code, 0, out)

    def test_secrets_are_named_when_unpinned(self):
        code, out = self.run_on(
            "steps:\n  - uses: actions/cache@v6\n"
            "  - env:\n      PW: ${{ secrets.PW }}\n"
        )
        self.assertEqual(code, 1)
        self.assertIn("liest Secrets in Zeile 4", out)

    def test_default_checks_repo_workflows(self):
        # Ohne Argumente prueft das Skript die echten Workflow-Dateien des Repos.
        paths = sorted(cap.WORKFLOWS.glob("*.yml"))
        self.assertTrue(paths, "keine Workflow-Dateien gefunden")
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = cap.main([])
        self.assertEqual(code, 0, out.getvalue())


if __name__ == "__main__":
    unittest.main()
