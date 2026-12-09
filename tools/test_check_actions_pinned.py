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
IF_SIGNED = cap.IF_SIGNED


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

    def run_job_check(self, text: str, job: str = "release-signed") -> tuple[int, str]:
        with tempfile.TemporaryDirectory() as tmp:
            wf = pathlib.Path(tmp) / "wf.yml"
            wf.write_text(text, encoding="utf-8")
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                code = cap.main(["--secrets-job", job, str(wf)])
        return code, out.getvalue()

    SEPARATED = (
        "on: push\n"
        "jobs:\n"
        "  build-and-unit:\n"
        "    steps:\n"
        f"      - uses: actions/checkout@{SHA}\n"
        f"      - uses: gradle/actions/setup-gradle@{SHA} # v5\n"
        "  release-signed:\n"
        "    needs: build-and-unit\n"
        f"    if: {IF_SIGNED}\n"
        "    steps:\n"
        f"      - uses: actions/checkout@{SHA} # v7\n"
        "      - env:\n"
        "          KS: ${{ secrets.KS }}\n"
        "        run: echo\n"
    )

    def secret_in_unit_job(self, expr: str) -> str:
        return self.SEPARATED.replace(
            "  release-signed:\n",
            "      - env:\n          X: ${{ " + expr + " }}\n        run: echo\n  release-signed:\n",
        )

    def test_m2_secret_by_index_in_other_job_fails(self):
        code, out = self.run_job_check(self.secret_in_unit_job("secrets['KS']"))
        self.assertEqual(code, 1, out)
        self.assertIn("wf.yml:8: Secret ausserhalb von Job release-signed (Job build-and-unit)", out)

    def test_m3_tojson_secrets_in_other_job_fails(self):
        code, out = self.run_job_check(self.secret_in_unit_job("toJSON(secrets)"))
        self.assertEqual(code, 1, out)
        self.assertIn("wf.yml:8: Secret ausserhalb", out)

    def test_secrets_inherit_in_other_job_fails(self):
        text = self.SEPARATED.replace(
            "  release-signed:\n",
            "  reuse:\n    uses: ./.github/workflows/other.yml\n    secrets: inherit\n  release-signed:\n",
        )
        code, out = self.run_job_check(text)
        self.assertEqual(code, 1, out)
        self.assertIn("wf.yml:9: Secret ausserhalb von Job release-signed (Job reuse)", out)

    def test_secrets_job_option_text_is_no_secret(self):
        text = self.SEPARATED.replace(
            f"      - uses: gradle/actions/setup-gradle@{SHA} # v5\n",
            "      - run: python3 tools/check_actions_pinned.py --secrets-job release-signed\n",
        )
        code, out = self.run_job_check(text)
        self.assertEqual(code, 0, out)

    def test_m5_signing_job_without_if_fails(self):
        code, out = self.run_job_check(self.SEPARATED.replace(f"    if: {IF_SIGNED}\n", ""))
        self.assertEqual(code, 1, out)
        self.assertIn("Job release-signed hat keine if-Bedingung", out)

    def test_m6_signing_job_if_with_pull_request_fails(self):
        text = self.SEPARATED.replace(IF_SIGNED, IF_SIGNED + " || github.event_name == 'pull_request'")
        code, out = self.run_job_check(text)
        self.assertEqual(code, 1, out)
        self.assertIn("pull_request", out)

    def test_signing_job_if_without_tags_fails(self):
        text = self.SEPARATED.replace(" || startsWith(github.ref, 'refs/tags/')", "")
        code, out = self.run_job_check(text)
        self.assertEqual(code, 1, out)
        self.assertIn("refs/tags/", out)

    def test_m8_signing_job_if_widened_to_every_push_fails(self):
        text = self.SEPARATED.replace(IF_SIGNED, IF_SIGNED + " || github.event_name == 'push'")
        code, out = self.run_job_check(text)
        self.assertEqual(code, 1, out)
        self.assertIn("weicht von IF_SIGNED ab", out)

    def test_real_build_yml_signing_job_if_is_exactly_if_signed(self):
        lines = (cap.WORKFLOWS / "build.yml").read_text(encoding="utf-8").splitlines()
        self.assertEqual(cap.job_if(lines, cap.job_of_lines(lines), "release-signed"), IF_SIGNED)

    def test_signing_job_multiline_if_is_read(self):
        text = self.SEPARATED.replace(f"    if: {IF_SIGNED}\n", f"    if: >-\n      {IF_SIGNED}\n")
        code, out = self.run_job_check(text)
        self.assertEqual(code, 0, out)

    def test_secrets_only_in_signing_job_passes(self):
        code, out = self.run_job_check(self.SEPARATED)
        self.assertEqual(code, 0, out)
        self.assertIn("Secrets nur im Job release-signed", out)

    def test_secret_in_other_job_fails(self):
        text = self.SEPARATED.replace(
            "  release-signed:\n",
            "      - env:\n          PW: ${{ secrets.PW }}\n        run: echo\n  release-signed:\n",
        )
        code, out = self.run_job_check(text)
        self.assertEqual(code, 1, out)
        self.assertIn("wf.yml:8: Secret ausserhalb von Job release-signed (Job build-and-unit)", out)

    def test_secret_in_workflow_env_fails(self):
        text = "env:\n  PW: ${{ secrets.PW }}\n" + self.SEPARATED
        code, out = self.run_job_check(text)
        self.assertEqual(code, 1, out)
        self.assertIn("(Workflow-Kopf)", out)

    def test_third_party_action_in_signing_job_fails(self):
        text = self.SEPARATED + f"      - uses: android-actions/setup-android@{SHA} # v4\n"
        code, out = self.run_job_check(text)
        self.assertEqual(code, 1, out)
        self.assertIn("android-actions/setup-android@", out)
        self.assertIn("nur actions/* erlaubt", out)

    def test_secrets_without_signing_job_fail(self):
        code, out = self.run_job_check(self.SEPARATED, job="signieren")
        self.assertEqual(code, 1, out)
        self.assertIn("hat aber keinen Job signieren", out)

    def test_workflow_without_secrets_passes(self):
        code, out = self.run_job_check(f"jobs:\n  scan:\n    steps:\n      - uses: actions/checkout@{SHA}\n")
        self.assertEqual(code, 0, out)

    def test_missing_job_name_fails(self):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = cap.main(["--secrets-job"])
        self.assertEqual(code, 1, out.getvalue())

    def test_repo_build_workflow_separates_signing(self):
        # Die echte build.yml: Signier-Secrets nur im Job release-signed, dort nur actions/*.
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = cap.main(["--secrets-job", "release-signed", str(cap.WORKFLOWS / "build.yml")])
        self.assertEqual(code, 0, out.getvalue())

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
