"""JARVIS call backend — FastAPI entry point.

One system, two entry styles:
- Simulation (default): browser demo at /demo and the JSON/WebSocket API below.
  Zero accounts, zero cost, fully tested.
- Real telephony: set JARVIS_PROVIDER=twilio (see providers.py + README).

Conversation shape: consent line -> script flow -> (policy permitting) free AI
conversation with caller history -> summary saved for next time.
"""
import json
import os
import time
import uuid
from dataclasses import dataclass, field
from pathlib import Path

from fastapi import FastAPI, HTTPException, WebSocket, WebSocketDisconnect
from fastapi.responses import HTMLResponse, JSONResponse
from pydantic import BaseModel

from . import policy
from .brain import display_name, make_brain, summarize
from .flow import ScriptFlow, is_no
from .history import Caller, HistoryStore
from .providers import get_provider

BASE = Path(__file__).resolve().parent.parent
DB_PATH = os.environ.get("JARVIS_CALL_DB", str(BASE / "data" / "jarvis_calls.db"))
if DB_PATH != ":memory:":
    Path(DB_PATH).parent.mkdir(parents=True, exist_ok=True)

STORE = HistoryStore(DB_PATH)
BRAIN = make_brain()
PROVIDER = get_provider()

app = FastAPI(title="JARVIS Call Backend")


@dataclass
class Session:
    id: str
    phone: str
    direction: str
    script_id: str
    caller: object = None
    phase: str = "consent"          # consent -> script -> ai -> done
    flow_state: object = None
    collected: dict = field(default_factory=dict)
    transcript: list = field(default_factory=list)
    started_at: float = field(default_factory=time.time)
    summaries: list = field(default_factory=list)


SESSIONS = {}


def _name_for(session) -> str:
    return display_name(session.caller)


def _say(session, text, phase):
    session.transcript.append({"who": "jarvis", "text": text})
    return {"type": "speak", "text": text, "phase": phase}


def _finish(session, outcome):
    summary = summarize(session.caller, session.collected, session.transcript, outcome)
    STORE.add_call(
        phone=session.phone,
        direction=session.direction,
        script_id=session.script_id,
        summary=summary,
        transcript=session.transcript,
        outcome=outcome,
        started_at=session.started_at,
    )
    session.phase = "done"
    return {"type": "ended", "outcome": outcome, "summary": summary}


# ---------------------------------------------------------------------------
# HTTP API
# ---------------------------------------------------------------------------
class CallerIn(BaseModel):
    phone: str
    name: str = ""
    relation: str = ""
    lang: str = "hinglish"
    notes: str = ""
    allow_brain: bool = False


class CallIn(BaseModel):
    phone: str
    script_id: str = "family"
    direction: str = "outbound"      # outbound | inbound
    approval_token: str | None = None


@app.get("/")
def root():
    return {"service": "jarvis-call-backend", "provider": PROVIDER.name,
            "brain": type(BRAIN).__name__, "demo": "/demo", "health": "/health"}


@app.get("/health")
def health():
    return {"ok": True}


@app.post("/callers")
def upsert_caller(body: CallerIn):
    c = STORE.upsert_caller(Caller(
        phone=body.phone, name=body.name, relation=body.relation,
        lang=body.lang, notes=body.notes, allow_brain=body.allow_brain,
    ))
    return {"ok": True, "caller": {"phone": c.phone, "name": c.name,
            "relation": c.relation, "allow_brain": c.allow_brain}}


@app.get("/callers/{phone}")
def caller_detail(phone: str):
    c = STORE.get_caller(phone)
    if c is None:
        raise HTTPException(status_code=404, detail="unknown caller")
    return {
        "caller": {"phone": c.phone, "name": c.name, "relation": c.relation,
                   "allow_brain": c.allow_brain, "brain_allowed": policy.brain_allowed(c)},
        "call_count": STORE.call_count(phone),
        "summaries": STORE.last_summaries(phone, 5),
        "calls": STORE.recent_calls(phone, 5),
    }


@app.post("/calls")
def start_call(body: CallIn):
    if body.script_id not in ("family", "support", "callback"):
        raise HTTPException(status_code=400, detail=f"unknown script: {body.script_id}")
    if body.direction == "outbound" and not policy.outbound_approved(body.approval_token):
        raise HTTPException(
            status_code=403,
            detail="outbound calls need the operator approval token (JARVIS_APPROVE_TOKEN)",
        )
    caller = STORE.get_caller(body.phone)
    try:
        placed = PROVIDER.initiate_outbound(body.phone, "pending")
    except RuntimeError as e:
        raise HTTPException(status_code=503, detail=str(e))
    sid = uuid.uuid4().hex[:12]
    session = Session(id=sid, phone=body.phone, direction=body.direction,
                      script_id=body.script_id, caller=caller)
    session.summaries = STORE.last_summaries(body.phone, 3)
    SESSIONS[sid] = session
    placed = PROVIDER.initiate_outbound(body.phone, sid)
    return {
        "session_id": sid,
        "provider_call_id": placed.get("provider_call_id"),
        "provider": PROVIDER.name,
        "brain_allowed": policy.brain_allowed(caller),
        "ws_url": f"/ws/call/{sid}",
    }


# ---------------------------------------------------------------------------
# Live conversation (WebSocket). Simulation protocol:
#   server -> {"type":"speak","text":...,"phase":"consent|script|ai"}
#   client -> {"type":"transcript","text":"..."} | {"type":"hangup"}
#   server -> {"type":"ended","outcome":...,"summary":...}
# ---------------------------------------------------------------------------
@app.websocket("/ws/call/{session_id}")
async def call_ws(ws: WebSocket, session_id: str):
    session = SESSIONS.get(session_id)
    if session is None:
        await ws.close(code=4404)
        return
    await ws.accept()
    name = _name_for(session)
    consent = policy.CONSENT_LINE.format(name=name)
    await ws.send_json(_say(session, consent, "consent"))
    try:
        while session.phase != "done":
            msg = await ws.receive_json()
            kind = msg.get("type")
            if kind == "hangup":
                await ws.send_json(_finish(session, "hangup"))
                break
            if kind != "transcript":
                continue
            text = (msg.get("text") or "").strip()
            session.transcript.append({"who": "caller", "text": text})

            if session.phase == "consent":
                if is_no(text):
                    await ws.send_json(_say(session, policy.DECLINE_LINE.format(name=name), "script"))
                    await ws.send_json(_finish(session, "declined"))
                    break
                flow = ScriptFlow(session.script_id)
                session.flow_state, reply = flow.start({"name": name})
                session.phase = "script"
                await ws.send_json(_say(session, reply.text, "script"))
                continue

            if session.phase == "script":
                flow = ScriptFlow(session.script_id)
                reply = flow.handle(session.flow_state, text, {"name": name})
                session.collected = dict(session.flow_state.collected)
                if reply.handoff_ai:
                    await ws.send_json(_say(session, reply.text, "script"))
                    if policy.brain_allowed(session.caller):
                        session.phase = "ai"
                    else:
                        await ws.send_json(_say(
                            session,
                            f"Theek hai {name} ji, maine sab likh liya hai aur aage bata dunga. Dhanyavaad!",
                            "script"))
                        await ws.send_json(_finish(session, "script-complete"))
                        break
                    continue
                await ws.send_json(_say(session, reply.text, "script"))
                if reply.done:
                    await ws.send_json(_finish(session, "script-complete"))
                    break
                continue

            if session.phase == "ai":
                answer = BRAIN.reply(session.caller, session.summaries,
                                     session.collected, text)
                await ws.send_json(_say(session, answer, "ai"))
                continue
    except WebSocketDisconnect:
        if session.phase != "done":
            _finish(session, "disconnect")
    finally:
        SESSIONS.pop(session_id, None)
        try:
            await ws.close()
        except Exception:
            pass


# ---------------------------------------------------------------------------
# Browser demo: mic (SpeechRecognition) -> transcript -> JARVIS -> speech out.
# Incoming-call simulation (no approval token needed); outbound is API-only.
# ---------------------------------------------------------------------------
DEMO_HTML = """<!doctype html>
<html lang="hi"><head><meta charset="utf-8"><title>JARVIS Call Demo</title>
<style>body{font-family:system-ui;margin:2rem;max-width:640px}button{padding:.6rem 1rem;margin:.25rem}
#log{border:1px solid #ccc;border-radius:8px;padding:1rem;height:300px;overflow:auto}
.jarvis{color:#0b5cad}.caller{color:#060}.sys{color:#888}</style></head>
<body>
<h1>JARVIS Call Demo</h1>
<p>Browser se bina paise ke voice test. Pehle caller banao, phir call shuru karo,
mic se bolo — JARVIS sunega, script chalayega, history yaad rakhega.</p>
<div>
 <button onclick="makeCaller('+919999999999','Ramesh','papa')">Papa ko add karo</button>
 <button onclick="makeCaller('+918888888888','Customer','customer')">Customer add karo</button>
</div>
<div style="margin:.8rem 0">
 <button onclick="startCall('family')">Family call</button>
 <button onclick="startCall('support')">Support call</button>
 <button onclick="startCall('callback')">Callback call</button>
</div>
<div>
 <button id="micBtn" onclick="toggleMic()" disabled>🎙 Mic on karo</button>
 <input id="txt" placeholder="type karke bhi bhej sakte ho" size="34">
 <button onclick="sendText()">Bhejo</button>
 <button onclick="hangup()">Call band karo</button>
</div>
<div id="log"></div>
<script>
let ws=null, phone='+919999999999', rec=null, listening=false;
const logEl=document.getElementById('log'), micBtn=document.getElementById('micBtn');
function log(cls,txt){const d=document.createElement('div');d.className=cls;d.textContent=txt;logEl.appendChild(d);logEl.scrollTop=logEl.scrollHeight;}
async function makeCaller(p,n,r){phone=p;await fetch('/callers',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({phone:p,name:n,relation:r,allow_brain:true})});log('sys','Caller add: '+n+' ('+r+')');}
function speak(text){try{const u=new SpeechSynthesisUtterance(text);u.lang='hi-IN';speechSynthesis.cancel();speechSynthesis.speak(u);}catch(e){}}
async function startCall(script){
  const res=await fetch('/calls',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({phone:phone,script_id:script,direction:'inbound'})});
  const data=await res.json();
  if(!res.ok){log('sys','Error: '+JSON.stringify(data));return;}
  ws=new WebSocket('ws://'+location.host+data.ws_url);
  ws.onmessage=(ev)=>{const m=JSON.parse(ev.data);
    if(m.type==='speak'){log('jarvis','JARVIS: '+m.text);speak(m.text);}
    if(m.type==='ended'){log('sys','Call khatam. Summary: '+m.summary);stopMic();ws=null;micBtn.disabled=true;}};
  ws.onopen=()=>{log('sys','Call judi. JARVIS bolega...');micBtn.disabled=false;};
}
function sendText(){const t=document.getElementById('txt').value.trim();if(!t||!ws)return;log('caller','Tum: '+t);ws.send(JSON.stringify({type:'transcript',text:t}));document.getElementById('txt').value='';}
function hangup(){if(ws){ws.send(JSON.stringify({type:'hangup'}));}}
function toggleMic(){
  if(listening){stopMic();return;}
  const SR=window.SpeechRecognition||window.webkitSpeechRecognition;
  if(!SR){log('sys','Is browser mein mic recognition nahi hai — type karke bhejo.');return;}
  rec=new SR();rec.lang='hi-IN';rec.interimResults=false;rec.continuous=true;
  rec.onresult=(e)=>{const t=e.results[e.results.length-1][0].transcript.trim();if(t){log('caller','Tum: '+t);if(ws)ws.send(JSON.stringify({type:'transcript',text:t}));}};
  rec.onend=()=>{if(listening){try{rec.start();}catch(e){}}};
  rec.start();listening=true;micBtn.textContent='🎙 Mic band karo';
}
function stopMic(){listening=false;try{rec&&rec.stop();}catch(e){}micBtn.textContent='🎙 Mic on karo';}
document.getElementById('txt').addEventListener('keydown',e=>{if(e.key==='Enter')sendText();});
</script></body></html>"""


@app.get("/demo", response_class=HTMLResponse)
def demo():
    return DEMO_HTML


if __name__ == "__main__":
    import uvicorn
    uvicorn.run(app, host="127.0.0.1", port=8000)
