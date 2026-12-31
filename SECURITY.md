# Security policy

JARVIS is a personal assistant that runs its most sensitive work on the phone: it can place
calls, send messages, run shell commands through Shizuku, read the screen when asked, and hold
an AI API key. Security reports are taken seriously and privately.

## Reporting a vulnerability

Please **do not** open a public issue for a security problem. Instead, use GitHub's
[private vulnerability reporting](https://github.com/Rishu123-png/Jarvis-/security/advisories/new)
("Report a vulnerability" under the Security tab), or contact the maintainer through the
repository owner profile.

Include, if you can: the version (versionCode), Android version and device, a reproduction
path, and the impact as you see it. A short report is fine — a wrong guess about impact is
better than silence.

There is no bug bounty and no response-time promise, but expect an acknowledgement, and a fix
or an explanation. Confirmed fixes ship in the next release and are credited in `CHANGELOG.md`
unless you ask not to be.

## What is in scope

- JARVIS executing an action the operator did not ask for (voice, routine, deep link, screen
  agent, archive import, share/incoming intents).
- Anything that lets another app or a web page drive JARVIS, read its private storage, or
  bypass the privacy PIN / biometric lock.
- The AI credential (`jarvis_ai`) leaking: in plaintext, in a backup/archive, in a URL, or to
  an address the operator did not configure.
- The archive import writing anything outside its allowlist of preference buckets.
- Fetches (downloads, webhooks, AI, weather, research) reaching private/loopback/link-local
  addresses they should not reach, or downloading unbounded bodies.
- The bundled Shizuku / voice-model payloads being substituted in transit or at build time.

## Standing design rules (enforced by tests and `tools/guard.py`)

- The privacy PIN is a PBKDF2 digest; lockout counters are written with `commit()`.
- `jarvis://run/<id>` links are **not** BROWSABLE and only run from the unlocked app shell.
- One confirmation policy (`ConfirmPolicy`) gates calls, messages, writes, fetches, captures,
  screen-driving presses and non-allowlisted shell commands — in voice and in routines alike.
- All URL-bearing features go through `engine/.../UrlGuard.kt`.
- Release builds on CI must be genuinely signed (`-PrequireReleaseSigning=true`); a missing
  keystore fails the build rather than falling back to the debug key.

## Supported versions

Only the latest release is supported. JARVIS is pre-1.0 in spirit if not in number: upgrade
early, and expect security fixes to land with the next versionCode bump.
