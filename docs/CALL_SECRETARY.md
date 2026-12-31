# Call Secretary — JARVIS khud call uthaye, baat kare, summary de

**One-line promise:** aap busy ho, phone baja — JARVIS call uthata hai, caller se
tasalli-bakhsh baat karke message leta hai (ya calendar jaise sawaalon ka jawab deta hai),
aur call khatam hote hi aapko summary bhejta hai: *kisne call kiya, kya kaha, kya karna hai.*

Default **OFF**. Operator switch on karega tabhi JARVIS isi kaam ke liye jagta hai —
ye ROADMAP ke "unless the operator asks" rule ke andar aata hai, aur safety rails
(§6) permanent hain, koi setting unhe band nahi karti.

---

## 1 · Teen scenarios (ye system kya karega)

1. **Meeting mein ho.** Rahul call karta hai. JARVIS uthata hai: *"Namaste, main JARVIS hoon —
   [naam] ke assistant. Woh abhi meeting mein hain; main message le sakta hoon."* Rahul bolta
   hai kal 4 baje wali meeting confirm karni hai. JARVIS calendar dekh kar confirm karta hai,
   dhanyavaad bolta hai, aur aapko notification aati hai: *"JARVIS ne call uthayi — Rahul:
   kal 4 PM meeting confirm."*
2. **Spam hai.** Unknown number se call aati hai. Screening mein pata chalta hai spam-pattern
   hai — JARVIS ring hone hi nahi deta, call reject + log ho jata hai. Aapko kuch sunna hi nahi padta.
3. **Ghar wale star-marked hain.** Maa ki call aati hai — rules kehte hain ye bypass hain:
   JARVIS bilkul nahi utthayega, phone aam taur par bajega aur aap khud uthayenge. Family kabhi
   machine ke peeche nahi chhukti.

## 2 · Android ki asaliyat (imaandari wala box)

Teen cheezein Android khud tay karta hai, app nahi:

1. **Call screen karna** (ring se pehle spam/unknown pehchanna) — `CallScreeningService`
   se officially supported hai. Ye bina default-dialer bane bhi chal sakta hai agar user
   call-screening role de.
2. **Call auto-answer karna** — `TelecomManager.acceptRingingCall()` ko
   `ANSWER_PHONE_CALLS` permission chahiye, aur Android 12+ par bharosemand tareeke se
   sirf **default phone app (ROLE_DIALER)** banne par chalta hai.
3. **Call par awaaz inject karna** (caller ko JARVIS ki awaaz sunana) — ye sabse sakht
   limit hai. Stock Android third-party apps ko live call ke uplink mein audio likhne
   nahi deta. Kuch devices par `MODE_IN_CALL` + voice-call audio route ka tarika kaam
   karta hai, kuch par nahi. **Isi liye capability probe hai** (§8): device par jo hoga,
   SUBSYSTEMS panel wahi sach dikhayega — jhoot nahi bolega.

Matlab: *screening har jagah, baat karna device-capable jagah.* Jahan audio-route na chale,
wahan JARVIS call nahi utthayega — decline karke message bhejega (agar permission ho) ya
sirf summary dega. Kabhi aadha-toota call-behaviour nahi hoga.

## 3 · Capability tiers

| Tier | Kya milega | Zaroorat |
| --- | --- | --- |
| **T1 · Screen only** | Spam/unknown pehchan, caller announcement (naam + context bola jayega), auto-reject spam, missed-call summary | Call-screening role + READ_PHONE_STATE + contacts |
| **T2 · Answer + talk** | JARVIS call uthayega, greeting bolega, baat karega, message lega, summary bhejega | T1 + default dialer role + ANSWER_PHONE_CALLS + RECORD_AUDIO + device audio-route probe PASS |
| **T3 · Message fallback** | Uthana possible nahi to caller ko decline-with-message (SMS draft aapke naam se, aapki approval par) | T1 + SEND_SMS (opt-in) |

Tier device par probe karke set hota hai; user galat tier par force nahi kar sakta —
galat setting se toota hua call-experience banega, jo stability ke khilaf hai.

## 4 · Permissions matrix

| Permission / role | Kyun | Kab |
| --- | --- | --- |
| `READ_PHONE_STATE` | Caller number + call state | T1 se |
| `READ_CONTACTS` | Naam, starred, groups | T1 se |
| Role: call screening | Ring se pehle decision | T1 se |
| `ANSWER_PHONE_CALLS` | Auto-answer | T2 |
| Role: default dialer | Auto-answer + InCallService | T2 |
| `RECORD_AUDIO` | Caller ki baat sunna (STT) | T2 |
| `POST_NOTIFICATIONS` | Live call status + summary | Sab |
| `SEND_SMS` | Decline-with-message | T3, alag opt-in |

Phone-state aur audio permissions runtime runtime par maange jayenge, ek-ek karke,
har baar wajah bata kar — bundle mein nahi.

## 5 · Call flow (state machine)

```
RINGING
  └─ SCREEN ── caller pehchano: contact? starred? spam-score? recent calls? routine rules?
       ├─ EMERGENCY (112...) ──────────────► bypass, aam ring, JARVIS haath nahi lagayega
       ├─ STARRED / FAMILY ────────────────► bypass, aam ring
       ├─ SPAM-PATTERN ────────────────────► reject silently, log, koi ring nahi
       ├─ UNKNOWN ─────────────────────────► announce karo (TTS naam/number/context)
       │                                      └─ user 20s mein na uthaye ──► T3 fallback
       └─ CONTACT + rule match ────────────► ANSWER (T2) ya T3 fallback
                    │
                 GREET ── "Namaste, main JARVIS hoon — [naam] ke assistant..."
                    │
                 LISTEN ── caller ki baat STT se, har turn par transcript
                    │
                 RESPOND ── sirf allowed jaankari (calendar busy/free, ETA,
                    │         message lena). Banned topics par politely mana (§6)
                    │
                 CLOSE ── "Dhanyavaad, main [naam] ko bata dunga." ──► hang up
                    │
                 REPORT ── summary notification + call-log entry + transcript
                              (na chaahe to voice-note: "JARVIS ne call uthayi thi...")
```

**Human takeover:** call ke dauraan ek persistent notification rahegi —
*STOP JARVIS* button. Dabate hi JARVIS chup, call aapko handover (audio route user ke
kaan tak) ya call khatam — jo device support kare. Kill switch Quick Settings tile par
bhi rahega.

## 6 · Safety rails (permanent, setting se band nahi hote)

- **Disclosure pehle:** pehli line hamesha batayegi ki caller machine se baat kar raha hai.
  Kabhi insaan hone ka naatak nahi.
- **Default OFF**, aur sirf operator ke switch se ON. Switch UI mein dikhega, notification
  mein dikhega — JARVIS kabhi chhup kar nahi utthata.
- **Emergency bypass:** 112/911 aur emergency services ko JARVIS kabhi screen/answer nahi karta.
- **Starred/family bypass:** jo numbers aapne star kiye, unko JARVIS kabhi nahi utthata.
- **Banned topics:** paise, OTP, password, personal data (number/address), vaade/booking
  confirm karna JARVIS khud nahi karega. Caller in par zor de to: *"Ye main confirm nahi kar
  sakta. Main [naam] ko bata dunga, woh khud call karenge."*
- **Time/turn cap:** maximum ~90 second aur ~6 turn. Uske baad politely wrap-up.
- **"Owner se baat karo"** caller bole to turant aapko notification + (permission ho to)
  missed-call style alert.
- **Poora transcript** call log mein save hota hai — aap sab kabhi padh sakte ho kya bola gaya.
- **Spam auto-reject** hamesha log hota hai; galat reject par aap rule badal sakte ho.

## 7 · Automation integration (ye isi liye automation hai)

Engine mein — jo abhi hai usi pattern par — naya trigger, naye conditions, naye actions:

| Hissa | Naya | Abhi hai |
| --- | --- | --- |
| Trigger | `ON INCOMING CALL` (13 → 14) | time, calendar, place, ... |
| Conditions | `CALLER KIND` (contact / starred / unknown), `CALLER IS <contact>`, `IN FOCUS WINDOW` | 11 conditions |
| Actions | `JARVIS TAKE CALL`, `DECLINE + MESSAGE`, `ANNOUNCE CALLER`, `LOG CALL SUMMARY` | 63 types |

**Decision logic engine mein pure function hogi** — `CallPolicy.decide(caller, rules, context)`:
koi Android nahi, isliye JVM tests se prove hogi (kaunsi call, kis rule par, kya hoga).
App-side sirf us decision ko Telecom par lagu karega.

Example routines (user apni marzi se banayega):

- **Office hours:** 5 PM–9 PM, contact call → JARVIS uthaye, "busy hoon, message bata do"
  bole, summary bheje.
- **Unknown = pehle screen:** unknown number → JARVIS naam/context bole, user na uthaye
  20 second mein to spam-check ke baad reject.
- **Driving:** DND + motion state → JARVIS uthaye, sirf "urgent" ho to turant user ko batao.
- **Family hamesha bypass:** starred contacts par koi rule nahi — phone seedha bajta hai.

## 8 · Conversation design (JARVIS kya bolega)

- **Greet:** *"Namaste, main JARVIS hoon — [naam] ke assistant. Woh abhi available nahi hain.
  Main aapka message le sakta hoon, ya bata sakta hoon woh kab free honge."*
- **Allowed jawab:** calendar busy/free (haan/na — exact details nahi), meeting confirm
  karna caller ke kehne par note karna (calendar mein khud change JARVIS nahi karega —
  summary aapko jayegi, aap confirm karenge), ETA ("ghar pahunchne mein lagbhag 30 minute"
  — sirf agar location permission pehle se on hai), message lena.
- **Not allowed:** paise len-dena, OTP/verification, kisi teesre ki jaankari, vaade,
  gussa/jhagda escalation — har banned topic par ek hi shaant line:
  *"Ye main nahi kar sakta. Main [naam] ko zaroor bata dunga."*
- **Band karna:** *"Dhanyavaad [naam]. Main [naam-of-owner] ko abhi bata dunga.
  Namaste."* — phir call khatam, summary taiyaar.

Language: caller jiss bhasha mein bolega, JARVIS usi mein jawab dega (STT language detect →
TTS usi language mein). Hinglish supported hai kyunki poora voice stack Hinglish-aware hai.

## 9 · Reporting (call ke baad aapko kya milta hai)

- Notification: *"JARVIS ne call uthayi — Rahul Sharma, 52 second. Meeting confirm:
  kal 4 PM. [Summary suno] [Transcript] [Wapas call karo]"*
- Call log: caller, samay, duration, mode (auto-pick/screen/reject), poora transcript,
  audio note agar consent + capability ho.
- Dashboard par naya card: **CALLS TODAY** — handled / screened / rejected count.
- Optional: summary bol kar sunana jab aap phone uthayen ("2 calls JARVIS ne handle ki…").

## 10 · Setup flow (pehli baar)

1. Settings → Call Secretary → **switch ON** (kya hoga, saaf shabdon mein screen par).
2. Capability probe chalega: screening role? dialer role? audio-route test (ek chhota
   test-call loop khud par — bina network). Result SUBSYSTEMS-style panel mein:
   `CALL SCREENING ✓ · AUTO-ANSWER ✓ · TALK AUDIO ✓`.
3. Jitna tier pass, utna hi enable. Jo pass nahi, wahan T1/T3 fallback dikhayega — jhoot nahi.
4. Rules banayenge (automation pattern, §7). Starred/family bypass pehle se on rehte hain.
5. Test call button — khud ko dusre number se call karke JARVIS ko test karo.

## 11 · Build phases (stability-first order)

| Phase | Kaam | Risk |
| --- | --- | --- |
| **1 — Engine** | `ON INCOMING CALL` trigger + caller conditions + call actions catalog mein; `CallPolicy` pure decision function + JVM tests; guard counts/docs update. **Shipped 1.1.0.** | Low — pure Kotlin, tests se prove |
| **2 — Screening service** | `CallScreeningService`: caller pehchano, spam reject, announce, summary log. Koi answer nahi. **Shipped 1.1.0** — service + `CallLogStore` + dashboard card. | Low–Med — sirf screen, call haath nahi lagata |
| **3 — Answer + talk** | Default-dialer guided setup, auto-answer per rules, greeting→listen→respond loop, safety rails, live notification + STOP, summary. **Deferred** — device par capability probe (dialer role + audio route) pass hue bina claim nahi hoga. Policy mein `TAKE_MESSAGE` verdict taiyaar hai; service abhi use ring par map karta hai. | Medium — device-wise capability probe ke saath |
| **4 — Polish** | Decline-with-message (T3), driving/focus presets, routine share, call dashboard card. **Shipped 1.1.0** — ek exception: QR ki jagah `jarvis://` link share hai, kyunki build mein barcode (ZXing) library nahi hai. QR library aayegi to wahi share button QR banayega. | Low |

Phases 1, 2 aur 4 ek saath 1.1.0 mein ship hue — operator ke order par, taaki value pehle
mile aur answer-risk baad mein. Koi phase aadha-chhoda ship nahi hua. Phase 2 se hi
value milti hai (spam auto-cut + announcement) bina answer risk ke.

## 12 · Out of scope (is feature ke andar bhi)

- Caller ki recording kisi server par nahi jati — sab phone par.
- JARVIS khud kisi ko call nahi karega is feature se (callback aap khud karenge;
  "wapas call karo" button aapko dialer khol dega, JARVIS dial nahi karega).
- WhatsApp/Telegram calls par ye kaam nahi karta — sirf carrier (SIM) calls.
  WhatsApp par JARVIS already message bhej sakta hai operator ke kehne par.
- Bina operator switch ke koi listening nahi — microphone indicator aur notification
  hamesha dikhenge jab JARVIS call par ho.
