import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app.brain import OfflineBrain, build_messages, summarize  # noqa: E402
from app.history import Caller  # noqa: E402


class TestOfflineBrain(unittest.TestCase):
    def setUp(self):
        self.brain = OfflineBrain()
        self.papa = Caller(phone="+911", name="Ramesh", relation="papa")
        self.history = [{"summary": "Ramesh ji se baat hui: mood=theek hoon", "outcome": "hangup", "when": 1.0}]

    def test_references_last_call(self):
        r = self.brain.reply(self.papa, self.history, {}, "kya chal raha hai")
        self.assertIn("pichhli baar", r.lower())
        self.assertIn("Ramesh", r)

    def test_first_call_greets_without_history(self):
        r = self.brain.reply(self.papa, [], {}, "aur batao")
        self.assertIn("Ramesh", r)
        self.assertNotIn("Pichhli baar", r)

    def test_dawai_branch_remembers(self):
        r = self.brain.reply(self.papa, self.history, {}, "dawai li aapne?")
        self.assertIn("yaad", r)


class TestPromptAndSummary(unittest.TestCase):
    def test_build_messages_contains_history_and_relation(self):
        msgs = build_messages(
            Caller(phone="+911", name="Ramesh", relation="papa"),
            [{"summary": "bijli ka bill bharna tha", "outcome": "hangup", "when": 1.0}],
            {"work": "bill bharna"},
            "aur batao",
        )
        system = msgs[0]["content"]
        self.assertIn("Ramesh", system)
        self.assertIn("papa", system)
        self.assertIn("bijli ka bill", system)
        self.assertEqual(msgs[-1]["content"], "aur batao")

    def test_summarize_keeps_collected(self):
        s = summarize(Caller(phone="+911", name="Ramesh"), {"work": "bill bharna"}, [], "hangup")
        self.assertIn("Ramesh", s)
        self.assertIn("work=bill bharna", s)


if __name__ == "__main__":
    unittest.main()
