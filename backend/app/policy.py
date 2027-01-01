"""Who may talk to the free AI brain, who gets the script only, and who approves outbound.

Supervised by design (the same rule the Android app lives by): family / explicitly
allowlisted numbers get the brain; everyone else gets the script and a polite close.
Outbound calls need the operator approval token. Nothing here is optional decoration —
the API enforces it.
"""
import os

FAMILY_RELATIONS = {
    "papa", "mummy", "mom", "dad", "father", "mother",
    "bhai", "bhaiya", "didi", "behen", "sister", "brother",
    "wife", "husband", "beta", "beti", "family", "dada", "dadi", "nana", "nani",
}


def env_family_numbers() -> set:
    raw = os.environ.get("JARVIS_FAMILY_NUMBERS", "")
    return {p.strip() for p in raw.split(",") if p.strip()}


def brain_allowed(caller) -> bool:
    """True when this caller may go past the script into free AI conversation."""
    if caller is None:
        return False
    if caller.allow_brain:
        return True
    if caller.relation.strip().lower() in FAMILY_RELATIONS:
        return True
    return caller.phone in env_family_numbers()


def outbound_approved(token) -> bool:
    """Outbound calls need the operator token; no token configured = outbound disabled."""
    want = os.environ.get("JARVIS_APPROVE_TOKEN", "")
    return bool(want) and bool(token) and token == want


# Spoken first on every call: who JARVIS is, that it is an AI, and that the
# conversation is remembered. A "no" ends the call politely (handled in main.py).
CONSENT_LINE = (
    "Namaste, main JARVIS hoon — {name} ji ka AI assistant. "
    "Ye baat main yaad rakhunga taaki agli baar sahi se baat ho sake. "
    "Kya main aap se baat kar sakta hoon?"
)

DECLINE_LINE = "Koi baat nahi {name} ji, dhanyavaad. Main aapko pareshan nahi karunga."
