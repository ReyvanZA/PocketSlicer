import re
import unittest
from pathlib import Path

WORKFLOWS = Path(__file__).resolve().parents[2] / ".github" / "workflows"
SHA = re.compile(r"^[^@\s]+@[0-9a-f]{40}$")


class WorkflowPinningTest(unittest.TestCase):
    def test_every_action_is_pinned_to_a_commit(self):
        for path in WORKFLOWS.glob("*.yml"):
            for n, line in enumerate(path.read_text().splitlines(), 1):
                m = re.match(r"\s*(?:- )?uses:\s*(\S+)", line)
                if m and not m.group(1).startswith("./"):
                    self.assertRegex(m.group(1), SHA, f"{path.name}:{n}")

    def test_every_checkout_drops_credentials(self):
        for path in WORKFLOWS.glob("*.yml"):
            lines = path.read_text().splitlines()
            for n, line in enumerate(lines):
                if "actions/checkout@" in line:
                    block = []
                    for nxt in lines[n + 1:]:
                        if re.match(r"\s*- ", nxt) or not nxt.strip():
                            break
                        block.append(nxt)
                    self.assertIn("persist-credentials: false", "\n".join(block), f"{path.name}:{n + 1}")


if __name__ == "__main__":
    unittest.main()
