# JARVIS Call Backend

Ek proper backend system jo AI phone calls chalata hai — jaise aaj kal customer-support
AI agents karte hain. Flow hamesha ek jaisa hota hai:

1. **Consent line** — JARVIS batata hai ki wo AI hai aur baat yaad rakhega. Caller "nahi" bole to call band.
2. **Script** — pehle ek tay script chalti hai (family check-in, support triage, callback).
   Script data hai, code nahi — nayi script likhna matlab steps likhna.
3. **AI brain** — script ke baad, agar caller allowlist mein hai, to free AI conversation
   shuru hoti hai jo **history yaad rakhti hai**: pichhli calls ke summary brain ko dikhte
   hain, isliye JARVIS family se family ki tarah baat karta hai ("pichhli baar humne bill ki
   baat ki thi...").
4. **Summary save** — har call ka ek-line summary database mein save hota hai, jo agli call ka context banta hai.

## Abhi bina paise ke test karo (simulation mode)

```bash
cd backend
pip install -r requirements.txt
JARVIS_APPROVE_TOKEN=demo123 uvicorn app.main:app --reload --port 8000
```

Browser mein **http://127.0.0.1:8000/demo** kholo:
1. "Papa ko add karo" dabao (ya Customer)
2. "Family call" daba kar mic on karo aur bolo — JARVIS sunega, script chalayega,
   aur end mein memory save karega
3. Dobara call karo — JARVIS pichhli baat yaad dilayega

Mic na ho to text box se type karke bhi bhej sakte ho. Conversation bilkul asal wali
jaisi chalti hai; sirf phone network ki jagah browser hai.

## API

| Endpoint | Kaam |
|---|---|
| `GET /health` | server zinda hai? |
| `GET /demo` | browser demo page |
| `POST /callers` | caller jodo: `{phone, name, relation, allow_brain}` |
| `GET /callers/{phone}` | caller profile + pichhli calls ka itihaas |
| `POST /calls` | call shuru karo: `{phone, script_id, direction, approval_token}` |
| `WS /ws/call/{session_id}` | live baat-cheet (neeche protocol) |

WebSocket protocol: server `{"type":"speak","text":...,"phase":"consent|script|ai"}` bhejta hai;
client `{"type":"transcript","text":"..."}` ya `{"type":"hangup"}` bhejta hai; ant mein
server `{"type":"ended","outcome":...,"summary":...}` bhejkar band kar deta hai.

Outbound call ke liye operator token zaroori hai (`JARVIS_APPROVE_TOKEN` env se match) —
bina token ke outbound band hai. Inbound simulation mein token nahi chahiye.

## Scripts

`app/flow.py` ke `SCRIPTS` dict mein teen built-in scripts hain: `family`, `support`,
`callback`. Nayi script = naya dict entry (steps: `say`, `hear` = yes/choice/free,
`choices`, `collect`, `then`, `handoff`, `end`). Script khatam hone par handoff aata hai —
allowlist wale caller ko brain milta hai, baaki ko script ke saath hi polite close.

## Brain (AI)

- **Bina key ke (default):** `OfflineBrain` — history-aware template talker. Poora system
  (script, handoff, memory) isi par chal jata hai, zero cost.
- **Asli LLM ke saath:** ye env set karo, koi bhi OpenAI-compatible API kaam karega:
  `JARVIS_LLM_API_KEY`, `JARVIS_LLM_BASE_URL` (default `https://api.openai.com/v1`),
  `JARVIS_LLM_MODEL` (default `gpt-4o-mini`). API fail ho jaye to call band nahi hoti —
  brain khud offline mode par gir jata hai.

## Safety rules (code mein enforce)

- Har call ki shuruaat mein AI hone ki disclosure + consent; "nahi" = turant band.
- Sirf family/allowlist numbers ko free AI brain milta hai; unknown number ko sirf script.
- Outbound call bina operator token ke nahi hoti.
- Har call ki transcript + summary history mein save hoti hai.

## Asli phone call (provider step)

Asli phone number par call karne ke liye ek telephony provider chahiye hota hai — ye step
tumhe karna hoga kyunki ismein account, KYC aur chhota balance aata hai:

1. Provider chuno: **Exotel** (India-focused) ya **Twilio**. Chhota recharge karke ek number lo.
2. Server ko internet par dikhne wala URL do (apna domain, ya test ke liye ngrok tunnel).
3. `JARVIS_PROVIDER=twilio` set karo aur provider ke webhook/media-stream URL ko
   `/webhooks` + `/ws/...` par point karo — wiring points `app/providers.py` mein marked hain.

Dhyaan do: ye provider code path **abhi verified nahi hai** (account ke bina test nahi ho
sakta). Simulation mode poori tarah tested hai; provider judte hi wahi session layer asli
audio par chalegi (transcribe → brain → bolna). Phone se seedha SIM par baat karna koi bhi
ordinary app nahi kar sakta — provider wala rasta hi sahi aur legal hai.

## Env variables

| Variable | Matlab |
|---|---|
| `JARVIS_APPROVE_TOKEN` | outbound calls ka operator token |
| `JARVIS_FAMILY_NUMBERS` | comma-sep numbers jinhe brain milega |
| `JARVIS_LLM_API_KEY` / `JARVIS_LLM_BASE_URL` / `JARVIS_LLM_MODEL` | AI brain (optional) |
| `JARVIS_PROVIDER` | `simulation` (default) ya `twilio` |
| `JARVIS_CALL_DB` | history database ka path (default `backend/data/jarvis_calls.db`) |
| `TWILIO_ACCOUNT_SID` | Twilio account (provider mode) |

## Tests

```bash
pip install httpx   # sirf API tests ke liye
python3 -m unittest discover -s tests -v
```

25 tests: script flows ke saare branches, allowlist/policy, history recall, aur poori
API conversation — jismein dusri call par JARVIS ka pichhli baat yaad dilana bhi hai.

## Aage kya

- Android app ko is backend se jodna (Call Secretary ke saath) — phone par missed-call
  aaye to backend callback kare
- Provider audio streaming (live transcribe) jab number milega
- PC-core par is backend ko hamesha-on rakhna taaki JARVIS ghar ka brain ban jaye
