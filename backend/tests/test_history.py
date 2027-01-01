import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app.history import Caller, HistoryStore  # noqa: E402


class TestHistoryStore(unittest.TestCase):
    def setUp(self):
        self.store = HistoryStore(":memory:")

    def test_upsert_and_get(self):
        self.store.upsert_caller(Caller(phone="+911", name="Ramesh", relation="papa"))
        c = self.store.get_caller("+911")
        self.assertEqual(c.name, "Ramesh")
        self.assertEqual(c.relation, "papa")
        self.store.upsert_caller(Caller(phone="+911", name="Ramesh Kumar", relation="papa"))
        self.assertEqual(self.store.get_caller("+911").name, "Ramesh Kumar")

    def test_unknown_caller_is_none(self):
        self.assertIsNone(self.store.get_caller("+91unknown"))

    def test_calls_newest_first(self):
        self.store.add_call("+911", "inbound", "family", "pehli baat", [], "hangup",
                            started_at=100.0, ended_at=110.0)
        self.store.add_call("+911", "inbound", "family", "dusri baat", [], "hangup",
                            started_at=200.0, ended_at=210.0)
        got = self.store.last_summaries("+911", 2)
        self.assertEqual(got[0]["summary"], "dusri baat")
        self.assertEqual(got[1]["summary"], "pehli baat")
        self.assertEqual(self.store.call_count("+911"), 2)
        self.assertEqual(self.store.call_count("+999"), 0)


if __name__ == "__main__":
    unittest.main()
