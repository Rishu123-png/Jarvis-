"""Scripted call flows: deterministic steps first, then handoff to the AI brain.

A script is data (see SCRIPTS below), not code — new scenarios are added by writing
steps, the same way a JARVIS routine is written on the phone. The flow engine is pure:
utterance in, next step out. That makes every conversation branch unit-testable.
"""
import re
from dataclasses import dataclass, field


@dataclass
class FlowState:
    step_id: str = ""
    collected: dict = field(default_factory=dict)


@dataclass
class Reply:
    text: str
    done: bool = False
    handoff_ai: bool = False
    expects: str = ""        # "yes" | "choice" | "free" | "" (informational)


_YES = ("haan", "hanji", "haa ", "yes", "theek hai", "theekh", "bilkul", "ok", "okay", "sure", "bolo", "karo")
_NO = ("nahi", "naa ", "no ", "mat karo", "rehn", "band karo", "galat")


def is_yes(text: str) -> bool:
    t = " " + (text or "").strip().lower() + " "
    return any(w in t for w in _YES)


def is_no(text: str) -> bool:
    # Negation wins over yes-words: "nahi, mat karo" contains karo (a yes-word)
    # but it is plainly a refusal, and consent must err on the side of stopping.
    t = " " + (text or "").strip().lower() + " "
    return any(w in t for w in _NO)


def _fill(template: str, ctx: dict) -> str:
    out = template or ""
    for k, v in ctx.items():
        out = out.replace("{" + k + "}", str(v))
    out = re.sub(r"\{\w+\}", "", out)
    return re.sub(r"\s+", " ", out).strip()


# ---------------------------------------------------------------------------
# Built-in scripts. Steps: say, hear ("yes"|"choice"|"free"), choices {keyword: next},
# yes/no branches, collect (field name saved from the reply), then (next id),
# end (terminal), handoff (terminal -> AI brain when policy allows).
# ---------------------------------------------------------------------------
SCRIPTS = {
    "family": {
        "title": "Family check-in",
        "steps": [
            {"id": "greet", "say": "Namaste {name} ji, main JARVIS. Aap kaise hain?",
             "hear": "free", "collect": "mood", "then": "ask_help"},
            {"id": "ask_help", "say": "Koi kaam hai mujhse, ya bas haal-chaal karna tha?",
             "hear": "choice",
             "choices": {"kaam": "collect_work", "help": "collect_work", "batao": "collect_work",
                         "kuch kehna": "collect_work"},
             "then": "casual"},
            {"id": "collect_work", "say": "Bolo, kya kaam hai? Main likh raha hoon.",
             "hear": "free", "collect": "work", "then": "handoff"},
            {"id": "casual", "say": "Bahut badhiya. Ghar mein sab theek hai? Koi sandesh hai jo main unhe de dun?",
             "hear": "free", "collect": "message", "then": "handoff"},
            {"id": "handoff",
             "say": "Samajh gaya {name} ji, maine likh liya hai. Ab aaram se baat karte hain — batao, kya chal raha hai?",
             "handoff": True},
        ],
    },
    "support": {
        "title": "Customer support triage",
        "steps": [
            {"id": "greet",
             "say": "Namaste {name} ji, main JARVIS AI assistant hoon. Aapki kya madad kar sakta hoon — order, bill, ya phone/app ki dikkat?",
             "hear": "choice",
             "choices": {"order": "collect_order", "bill": "collect_bill",
                         "payment": "collect_bill", "phone": "collect_tech",
                         "app": "collect_tech", "tech": "collect_tech", "login": "collect_tech"},
             "then": "collect_generic"},
            {"id": "collect_order", "say": "Samajh gaya, order ki baat hai. Apna order number bata sakte hain?",
             "hear": "free", "collect": "order_no", "then": "close"},
            {"id": "collect_bill", "say": "Bill ki shikayat samajh gaya. Kya dikkat hai — zyada bill aaya ya payment atki hai?",
             "hear": "free", "collect": "bill_issue", "then": "close"},
            {"id": "collect_tech", "say": "Phone/app ki dikkat samajh gaya. Kya hota hai jab aap use karte hain?",
             "hear": "free", "collect": "tech_issue", "then": "close"},
            {"id": "collect_generic", "say": "Bataiye, kya dikkat hai? Main likh raha hoon taaki team sahi se madad kar sake.",
             "hear": "free", "collect": "problem", "then": "close"},
            {"id": "close",
             "say": "Dhanyavaad {name} ji. Maine sab likh liya hai: {order_no} {bill_issue} {tech_issue} {problem}. Hamari team jald hi aapse sampark karegi. Aur kuch madad chahiye?",
             "hear": "yes", "yes": "handoff2", "no": "end"},
            {"id": "handoff2",
             "say": "Bataiye, aur kya madad kar sakta hoon?",
             "handoff": True},
            {"id": "end",
             "say": "Bahut badhiya, dhanyavaad {name} ji. Main JARVIS hoon, jab chaaho call kar lena.",
             "end": True},
        ],
    },
    "callback": {
        "title": "Missed-call callback",
        "steps": [
            {"id": "greet", "say": "Namaste {name} ji, aapne call kiya tha. Main JARVIS hoon. Kya baat karni thi?",
             "hear": "free", "collect": "reason", "then": "end"},
            {"id": "end", "say": "Theek hai {name} ji, maine likh liya hai. Main sahi vyakti ko bata dunga. Dhanyavaad!",
             "end": True},
        ],
    },
}


class ScriptFlow:
    def __init__(self, script_id: str):
        if script_id not in SCRIPTS:
            raise KeyError(f"unknown script: {script_id}")
        self.script_id = script_id
        self.steps = {s["id"]: s for s in SCRIPTS[script_id]["steps"]}
        self.first_id = SCRIPTS[script_id]["steps"][0]["id"]

    def _ctx(self, state: FlowState, base: dict) -> dict:
        ctx = dict(base)
        ctx.update(state.collected)
        return ctx

    def _reply_for(self, step: dict, state: FlowState, base: dict) -> Reply:
        text = _fill(step.get("say", ""), self._ctx(state, base))
        if step.get("end"):
            return Reply(text=text, done=True, expects="")
        if step.get("handoff"):
            return Reply(text=text, handoff_ai=True, expects="free")
        return Reply(text=text, expects=step.get("hear", ""))

    def start(self, base: dict):
        state = FlowState(step_id=self.first_id)
        return state, self._reply_for(self.steps[self.first_id], state, base)

    def handle(self, state: FlowState, user_text: str, base: dict) -> Reply:
        step = self.steps[state.step_id]
        hear = step.get("hear", "")
        nxt = None
        t = (user_text or "").strip()
        if hear == "yes":
            if is_no(t):
                nxt = step.get("no")
            elif is_yes(t):
                nxt = step.get("yes")
            # unclear answer: stay on the step and fall through to then
        elif hear == "choice":
            low = t.lower()
            for kw, dest in (step.get("choices") or {}).items():
                if kw in low:
                    nxt = dest
                    break
        if step.get("collect") and t:
            state.collected[step["collect"]] = t
        if nxt is None:
            nxt = step.get("then")
        if nxt is None:
            # Nowhere to go: repeat as a terminal close rather than dead air.
            return Reply(text=_fill("Samajh gaya {name} ji, dhanyavaad!", self._ctx(state, base)),
                         done=True)
        state.step_id = nxt
        return self._reply_for(self.steps[nxt], state, base)
