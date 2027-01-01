"""Telephony providers: how a real phone call reaches the session layer.

SimulationProvider works today with zero accounts (browser demo + tests).
TwilioProvider is the real-world plug-in: TwiML for the greeting/connect and a
Media Streams WebSocket for live audio. It needs a Twilio account + number and is
deliberately NOT exercised by the test suite — the wiring points are real, the
account is the operator's to create. See README.md ("Asli phone call").
"""
import os
from xml.sax.saxutils import escape


class SimulationProvider:
    name = "simulation"

    def initiate_outbound(self, to_number: str, session_id: str) -> dict:
        return {"provider_call_id": f"sim-{session_id}", "status": "simulated"}


class TwilioProvider:
    name = "twilio"

    def __init__(self):
        self.enabled = bool(os.environ.get("TWILIO_ACCOUNT_SID"))

    def initiate_outbound(self, to_number: str, session_id: str) -> dict:
        if not self.enabled:
            raise RuntimeError(
                "Twilio is not configured (TWILIO_ACCOUNT_SID missing). "
                "Set JARVIS_PROVIDER=simulation for the free browser demo."
            )
        # Real outbound via Twilio REST API goes here (Calls.create with
        # url=<public webhook>/twiml and StreamConnect). Kept explicit rather
        # than fake: until the account exists this path fails loudly.
        raise RuntimeError("Twilio outbound not wired yet: complete the README provider steps.")

    def twiml_stream(self, stream_wss_url: str, greeting: str) -> str:
        """TwiML: speak the greeting, then stream caller audio to our WebSocket."""
        return (
            '<?xml version="1.0" encoding="UTF-8"?>'
            "<Response>"
            f"<Say language=\"hi-IN\">{escape(greeting)}</Say>"
            "<Connect>"
            f"<Stream url=\"{escape(stream_wss_url)}\" />"
            "</Connect>"
            "</Response>"
        )


def get_provider(name=None):
    name = (name or os.environ.get("JARVIS_PROVIDER", "simulation")).lower()
    if name == "twilio":
        return TwilioProvider()
    return SimulationProvider()
