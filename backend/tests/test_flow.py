import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app.flow import ScriptFlow  # noqa: E402


class TestFamilyFlow(unittest.TestCase):
    def test_full_family_path_to_handoff(self):
        flow = ScriptFlow("family")
        state, r = flow.start({"name": "Ramesh"})
        self.assertIn("Namaste Ramesh ji", r.text)
        r = flow.handle(state, "main theek hoon", {"name": "Ramesh"})
        self.assertIn("kaam hai mujhse", r.text)          # ask_help
        r = flow.handle(state, "bas haal chaal", {"name": "Ramesh"})
        self.assertIn("ghar mein sab", r.text.lower())  # casual
        r = flow.handle(state, "sab badhiya hai", {"name": "Ramesh"})
        self.assertTrue(r.handoff_ai)                     # script hands to brain
        self.assertEqual(state.collected.get("mood"), "main theek hoon")
        self.assertEqual(state.collected.get("message"), "sab badhiya hai")

    def test_work_branch_collects(self):
        flow = ScriptFlow("family")
        state, _ = flow.start({"name": "Sita"})
        flow.handle(state, "theek hoon", {"name": "Sita"})
        r = flow.handle(state, "ek kaam hai", {"name": "Sita"})
        self.assertIn("likh raha hoon", r.text)           # collect_work
        r = flow.handle(state, "bijli ka bill bharna hai", {"name": "Sita"})
        self.assertTrue(r.handoff_ai)
        self.assertEqual(state.collected.get("work"), "bijli ka bill bharna hai")


class TestSupportFlow(unittest.TestCase):
    def test_order_branch_and_close(self):
        flow = ScriptFlow("support")
        state, _ = flow.start({"name": "Amit"})
        r = flow.handle(state, "order ka masla hai", {"name": "Amit"})
        self.assertIn("order number", r.text)
        r = flow.handle(state, "12345", {"name": "Amit"})
        self.assertIn("12345", r.text)                    # echoed in the close
        self.assertFalse(r.done)                          # waits for yes/no
        r = flow.handle(state, "nahi, bas yahi tha", {"name": "Amit"})
        self.assertTrue(r.done)

    def test_unknown_problem_goes_generic(self):
        flow = ScriptFlow("support")
        state, _ = flow.start({"name": "Amit"})
        r = flow.handle(state, "kuch ajeeb si baat hai", {"name": "Amit"})
        self.assertIn("likh raha hoon", r.text)


class TestCallbackFlow(unittest.TestCase):
    def test_reason_collected_and_closed(self):
        flow = ScriptFlow("callback")
        state, r = flow.start({"name": "Suresh"})
        self.assertIn("call kiya tha", r.text)
        r = flow.handle(state, "paisa bhejna tha", {"name": "Suresh"})
        self.assertTrue(r.done)
        self.assertIn("likh liya", r.text)
        self.assertEqual(state.collected.get("reason"), "paisa bhejna tha")


if __name__ == "__main__":
    unittest.main()
