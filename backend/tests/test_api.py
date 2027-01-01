import os
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

# Environment must be set before app.main import (store/brain are built at import).
_TMP = tempfile.mkdtemp(prefix="jarvis-call-test-")
os.environ["JARVIS_CALL_DB"] = os.path.join(_TMP, "test.db")
os.environ["JARVIS_APPROVE_TOKEN"] = "test-token"
os.environ.pop("JARVIS_LLM_API_KEY", None)

from fastapi.testclient import TestClient  # noqa: E402

from app.main import app  # noqa: E402

client = TestClient(app)


def _make_call(phone, script="family", direction="inbound", token=None):
    body = {"phone": phone, "script_id": script, "direction": direction}
    if token is not None:
        body["approval_token"] = token
    return client.post("/calls", json=body)


class TestOutboundGate(unittest.TestCase):
    def test_outbound_needs_token(self):
        r = _make_call("+917000000001", direction="outbound")
        self.assertEqual(r.status_code, 403)
        r = _make_call("+917000000001", direction="outbound", token="wrong")
        self.assertEqual(r.status_code, 403)
        r = _make_call("+917000000001", direction="outbound", token="test-token")
        self.assertEqual(r.status_code, 200, r.text)
        self.assertIn("session_id", r.json())

    def test_unknown_script_rejected(self):
        r = _make_call("+917000000001", script="nope")
        self.assertEqual(r.status_code, 400)


class TestConversationWithMemory(unittest.TestCase):
    PHONE = "+919999999990"

    def setUp(self):
        r = client.post("/callers", json={
            "phone": self.PHONE, "name": "Ramesh", "relation": "papa", "allow_brain": True,
        })
        self.assertEqual(r.status_code, 200, r.text)

    def _run_family_call(self, brain_line, expect_memory_reference):
        r = _make_call(self.PHONE, direction="inbound")
        self.assertEqual(r.status_code, 200, r.text)
        sid = r.json()["session_id"]
        with client.websocket_connect(f"/ws/call/{sid}") as ws:
            m = ws.receive_json()
            self.assertEqual(m["phase"], "consent")
            self.assertIn("JARVIS", m["text"])
            ws.send_json({"type": "transcript", "text": "haan bolo"})
            m = ws.receive_json()
            self.assertIn("Ramesh", m["text"])                    # greet
            ws.send_json({"type": "transcript", "text": "main theek hoon"})
            m = ws.receive_json()
            self.assertIn("kaam hai mujhse", m["text"])           # ask_help
            ws.send_json({"type": "transcript", "text": "bas haal chaal"})
            m = ws.receive_json()
            self.assertIn("ghar mein sab", m["text"].lower())  # casual
            ws.send_json({"type": "transcript", "text": "sab badhiya hai"})
            m = ws.receive_json()
            self.assertEqual(m["phase"], "script")                # handoff line
            ws.send_json({"type": "transcript", "text": brain_line})
            m = ws.receive_json()
            self.assertEqual(m["phase"], "ai")                    # brain is talking now
            if expect_memory_reference:
                self.assertIn("pichhli baar", m["text"].lower())  # remembers last call!
            ws.send_json({"type": "hangup"})
            m = ws.receive_json()
            self.assertEqual(m["type"], "ended")

    def test_first_call_then_second_call_remembers(self):
        self._run_family_call("dawai li aapne?", expect_memory_reference=False)
        detail = client.get(f"/callers/{self.PHONE}").json()
        self.assertEqual(detail["call_count"], 1)
        self.assertIn("mood=", detail["summaries"][0]["summary"])
        self._run_family_call("kya chal raha hai", expect_memory_reference=True)
        detail = client.get(f"/callers/{self.PHONE}").json()
        self.assertEqual(detail["call_count"], 2)


class TestScriptOnlyForUnknownCaller(unittest.TestCase):
    def test_unknown_number_gets_script_not_brain(self):
        phone = "+916000000000"  # never registered
        r = _make_call(phone, direction="inbound")
        self.assertEqual(r.status_code, 200, r.text)
        self.assertFalse(r.json()["brain_allowed"])
        sid = r.json()["session_id"]
        with client.websocket_connect(f"/ws/call/{sid}") as ws:
            ws.receive_json()                                     # consent
            ws.send_json({"type": "transcript", "text": "haan"})
            ws.receive_json()                                     # greet
            ws.send_json({"type": "transcript", "text": "theek hoon"})
            ws.receive_json()                                     # ask_help
            ws.send_json({"type": "transcript", "text": "bas aise hi"})
            ws.receive_json()                                     # casual
            ws.send_json({"type": "transcript", "text": "sab theek hai"})
            m = ws.receive_json()                                 # handoff line
            self.assertEqual(m["phase"], "script")
            m = ws.receive_json()                                 # script-only close
            self.assertEqual(m["phase"], "script")
            self.assertIn("likh liya", m["text"])
            m = ws.receive_json()
            self.assertEqual(m["type"], "ended")
            self.assertEqual(m["outcome"], "script-complete")

    def test_declined_consent_ends_call(self):
        phone = "+915000000000"
        r = _make_call(phone, direction="inbound")
        sid = r.json()["session_id"]
        with client.websocket_connect(f"/ws/call/{sid}") as ws:
            ws.receive_json()
            ws.send_json({"type": "transcript", "text": "nahi, mat karo"})
            m = ws.receive_json()
            self.assertEqual(m["phase"], "script")
            m = ws.receive_json()
            self.assertEqual(m["type"], "ended")
            self.assertEqual(m["outcome"], "declined")


if __name__ == "__main__":
    unittest.main()
