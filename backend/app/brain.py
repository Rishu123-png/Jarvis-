"""The talker after the script: history-aware, family-style conversation.

Two implementations behind one interface:
- HttpBrain: any OpenAI-compatible chat API (JARVIS_LLM_* env). Used when a key exists.
- OfflineBrain: zero-key template talker that still uses caller history, so the full
  system — script, handoff, memory — works end-to-end before any API key is configured.

Either way a brain failure must never kill a call: HttpBrain falls back to OfflineBrain.
"""
import json
import os
import urllib.request


def display_name(caller) -> str:
    return (caller.name if caller and caller.name else "") or "dost"


def build_messages(caller, summaries, collected, user_text):
    name = display_name(caller)
    relation = (caller.relation if caller else "") or "parichit"
    hist = "\n".join(
        f"- Pichhli baat: {s['summary']}" for s in summaries if s.get("summary")
    ) or "Pehli baar baat ho rahi hai."
    script_bits = ", ".join(f"{k}: {v}" for k, v in collected.items() if v)
    system = (
        f"Tum JARVIS ho — {name} ji ke personal AI assistant, ek family member ki tarah. "
        f"{name} ji tumhare liye ek {relation} hain. Hindi/Hinglish mein natural, garama-garam "
        f"baat karo, jaise ghar ka member baat karta hai. Lambey jawab mat do — call par chhoti, "
        f"saaf baatein karo. Agar pichhli baaton ka zikr relevant ho to khud yaad dilao.\n"
        f"Pichhla itihaas:\n{hist}\n"
        f"Is call mein script se mili jaankari: {script_bits or 'kuch nahi'}"
    )
    return [
        {"role": "system", "content": system},
        {"role": "user", "content": user_text},
    ]


def summarize(caller, collected, transcript, outcome) -> str:
    """One-line memory of this call, written for the *next* call's brain."""
    name = display_name(caller)
    bits = []
    for k in ("work", "message", "reason", "order_no", "bill_issue", "tech_issue", "problem", "mood"):
        v = (collected or {}).get(k)
        if v:
            bits.append(f"{k}={v}")
    detail = "; ".join(bits)
    base = f"{name} ji se baat hui (natija: {outcome})"
    return f"{base}: {detail}" if detail else base


class OfflineBrain:
    """History-aware template talker. Deterministic, zero keys, zero network."""

    def reply(self, caller, summaries, collected, user_text) -> str:
        name = display_name(caller)
        t = (user_text or "").lower()
        last = ""
        for s in summaries:
            if s.get("summary"):
                last = s["summary"]
                break
        if "kaam" in t or "bata" in t:
            return (f"Bilkul {name} ji, maine likh liya hai — main aage bata dunga. "
                    f"Aur kuch kehna hai?")
        if "dawai" in t or "khana" in t or "tabiyat" in t:
            head = f"Pichhli baar humne baat ki thi — {last} " if last else ""
            return head + f"Main {name} ji ko yaad dila dunga. Aap chinta mat karo."
        if last:
            return (f"{name} ji, pichhli baar humne is baare mein baat ki thi — {last} "
                    f"Aaj kya chal raha hai, batayiye?")
        return (f"Bilkul {name} ji, main sun raha hoon. Aaj kya chal raha hai, "
                f"ya koi kaam hai mujhse?")


class HttpBrain:
    def __init__(self, base_url=None, api_key=None, model=None):
        self.base_url = (base_url or os.environ.get("JARVIS_LLM_BASE_URL", "https://api.openai.com/v1")).rstrip("/")
        self.api_key = api_key or os.environ.get("JARVIS_LLM_API_KEY", "")
        self.model = model or os.environ.get("JARVIS_LLM_MODEL", "gpt-4o-mini")
        self._fallback = OfflineBrain()

    def reply(self, caller, summaries, collected, user_text) -> str:
        try:
            body = json.dumps({
                "model": self.model,
                "messages": build_messages(caller, summaries, collected, user_text),
                "temperature": 0.7,
                "max_tokens": 220,
            }).encode("utf-8")
            req = urllib.request.Request(
                self.base_url + "/chat/completions",
                data=body,
                headers={
                    "Content-Type": "application/json",
                    "Authorization": f"Bearer {self.api_key}",
                },
                method="POST",
            )
            with urllib.request.urlopen(req, timeout=20) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            text = data["choices"][0]["message"]["content"].strip()
            return text or self._fallback.reply(caller, summaries, collected, user_text)
        except Exception:
            # A call must never die because an API did. Talk on, offline-style.
            return self._fallback.reply(caller, summaries, collected, user_text)


def make_brain():
    if os.environ.get("JARVIS_LLM_API_KEY"):
        return HttpBrain()
    return OfflineBrain()
