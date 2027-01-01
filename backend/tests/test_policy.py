import os
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app import policy  # noqa: E402
from app.history import Caller  # noqa: E402


class TestBrainAllowed(unittest.TestCase):
    def test_family_relation_allowed(self):
        self.assertTrue(policy.brain_allowed(Caller(phone="+911", relation="papa")))
        self.assertTrue(policy.brain_allowed(Caller(phone="+914", relation="Mummy")))

    def test_explicit_allow_brain(self):
        self.assertTrue(policy.brain_allowed(Caller(phone="+912", allow_brain=True)))

    def test_customer_script_only(self):
        self.assertFalse(policy.brain_allowed(Caller(phone="+913", relation="customer")))

    def test_unknown_caller_never(self):
        self.assertFalse(policy.brain_allowed(None))

    def test_env_family_numbers(self):
        old = os.environ.get("JARVIS_FAMILY_NUMBERS")
        os.environ["JARVIS_FAMILY_NUMBERS"] = "+919990000000, +918880000000"
        try:
            self.assertTrue(policy.brain_allowed(Caller(phone="+919990000000")))
            self.assertFalse(policy.brain_allowed(Caller(phone="+910000000000")))
        finally:
            if old is None:
                os.environ.pop("JARVIS_FAMILY_NUMBERS", None)
            else:
                os.environ["JARVIS_FAMILY_NUMBERS"] = old


class TestOutboundApproved(unittest.TestCase):
    def setUp(self):
        self._old = os.environ.get("JARVIS_APPROVE_TOKEN")

    def tearDown(self):
        if self._old is None:
            os.environ.pop("JARVIS_APPROVE_TOKEN", None)
        else:
            os.environ["JARVIS_APPROVE_TOKEN"] = self._old

    def test_no_token_configured_means_disabled(self):
        os.environ.pop("JARVIS_APPROVE_TOKEN", None)
        self.assertFalse(policy.outbound_approved("anything"))

    def test_matching_token_required(self):
        os.environ["JARVIS_APPROVE_TOKEN"] = "s3cret"
        self.assertTrue(policy.outbound_approved("s3cret"))
        self.assertFalse(policy.outbound_approved("wrong"))
        self.assertFalse(policy.outbound_approved(None))


if __name__ == "__main__":
    unittest.main()
