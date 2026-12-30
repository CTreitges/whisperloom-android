"""Caddy-Beispiel "Eigener Server" in der Anleitung: ohne Token darf keine Anfrage weitergeleitet werden.

Caddy sortiert Direktiven um: `handle` laeuft vor `respond`, egal wie sie in der Datei stehen. Nur in
`route { ... }` bleibt die Reihenfolge. Ohne den Block stand das Sprachmodell offen im Netz.
Ist die Variable leer, lautet der Vergleich "Bearer ", und ueber HTTP/2 kommt genau das an: darum @leer.
Aufruf: python3 -m unittest discover -s tools -p "test_*.py"  (oder: python3 -m pytest -q tools/)"""
import pathlib
import re
import unittest

DOCS = pathlib.Path(__file__).resolve().parent.parent / "docs"
GUIDES = ("ANLEITUNG.md", "research/self-hosted.md")


def caddy_blocks(markdown: str) -> list[str]:
    return re.findall(r"^```caddyfile\n(.*?)^```", markdown, re.DOTALL | re.MULTILINE)


def problem(block: str) -> str | None:
    """Warum der Block eine Anfrage ohne Token durchlassen kann; None, wenn er dicht ist."""
    lines = [re.sub(r"(^|\s)#.*", "", line).strip() for line in block.splitlines()]
    lines = [line for line in lines if line]
    text = "\n".join(lines)
    token = re.search(r'^@unauth not header Authorization "Bearer (\{env\.\w+\})"$', text, re.MULTILINE)
    if not token:
        return "Token-Pruefung @unauth fehlt"
    if f'@leer vars {token.group(1)} ""' not in lines:
        return "Pruefung auf ein leeres Token @leer fehlt oder meint eine andere Variable"
    stack: list[str] = []
    rules: set[str] = set()
    for line in lines:
        if line == "}":
            if stack.pop() == "route {":
                rules.clear()
            continue
        rule = re.match(r'respond (@unauth|@leer) .*\b401$', line)
        if rule and stack[1:] == ["route {"]:
            rules.add(rule.group(1))
        elif re.match(r"(handle|handle_path|reverse_proxy|respond)\b", line) and len(rules) < 2:
            return f"nicht hinter der 401-Regel in route: {line}"
        if line.endswith("{"):
            stack.append(line)
    return None


class SelfhostedCaddyTest(unittest.TestCase):
    def test_every_example_checks_the_token_first(self):
        for name in GUIDES:
            blocks = caddy_blocks((DOCS / name).read_text(encoding="utf-8"))
            self.assertEqual(len(blocks), 1, f"{name}: genau ein caddyfile-Block erwartet")
            self.assertIn("reverse_proxy", blocks[0], name)
            self.assertIsNone(problem(blocks[0]), name)

    def test_services_listen_on_localhost_unless_changed_on_purpose(self):
        for name in GUIDES:
            text = (DOCS / name).read_text(encoding="utf-8")
            start = text.index("Schritt 1 — Spracherkennung starten (speaches)")
            commands = "".join(re.findall(r"^```bash\n(.*?)^```", text[start:], re.DOTALL | re.MULTILINE))
            self.assertIn("-p 127.0.0.1:8000:8000", commands, name)
            self.assertIn("--host 127.0.0.1", commands, name)
            self.assertNotIn("0.0.0.0", commands, name)

    def test_the_check_finds_the_old_example_and_a_late_rule(self):
        rule = '@unauth not header Authorization "Bearer {env.T}"\n'
        unauth = 'respond @unauth "Unauthorized" 401\n'
        empty = '@leer vars {env.T} ""\nrespond @leer "Kein Token" 401\n'
        deny = unauth + empty
        proxy = "handle /v1/chat/* {\nreverse_proxy 127.0.0.1:11434\n}\n"
        self.assertIsNone(problem("a.de {\n" + rule + "route {\n" + deny + proxy + "respond 404\n}\n}\n"))
        for bad in (rule + deny + proxy, rule + "route {\n" + proxy + deny + "}\n",
                    rule + "route {\n" + deny + "}\n" + proxy, rule + "route {\n" + proxy + "}\n",
                    "route {\n" + deny + proxy + "}\n", rule + "route {\n" + unauth + proxy + "}\n",
                    rule + "route {\n" + unauth + proxy + empty + "}\n",
                    rule + "route {\n" + deny.replace("vars {env.T}", "vars {env.X}") + proxy + "}\n"):
            self.assertIsNotNone(problem("a.de {\n" + bad + "}\n"), bad)


if __name__ == "__main__":
    unittest.main()
