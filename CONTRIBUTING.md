# Contributing to JARVIS

Thank you for wanting to help. This is a large, opinionated codebase — roughly 50,000 lines of
Kotlin across `:app` and a pure-rules `:engine` module — so a few conventions up front will
save both of us time.

## The two rules that shape everything

1. **`:engine` is pure.** No `import android.` / `androidx.` — `tools/guard.py` enforces it.
   Anything that is a rule (URL policy, risk levels, parsing, matching) belongs there with a
   unit test; anything that touches a phone belongs in `:app`.
2. **The guard must stay green.** `python3 tools/guard.py` checks that the README, ROADMAP and
   CHANGELOG numbers agree with the code (action types, test suites/counts, versionCode), that
   the Shizuku pin agrees everywhere, that no new cleartext host appears, and that no component
   is exported needlessly. If you change one of those numbers, update the claims it checks —
   the guard prints exactly which line disagrees.

## Building and testing

```bash
./gradlew testDebugUnitTest                 # JVM suites (the bulk of the tests)
./gradlew assembleDebug                     # debug APK
./gradlew lintDebug lintRelease             # Android lint (report uploaded in CI)
python3 tools/guard.py                      # docs/pins/manifest agreement
```

Requirements: JDK 17 and Android SDK platform 34 (CI installs it for you). Release signing
comes from the environment (`CM_KEYSTORE_PATH` / `JARVIS_KEYSTORE_PATH` plus passwords); a
release build with `-PrequireReleaseSigning=true` and no keystore fails on purpose.

The Shizuku APK and the Vosk model are fetched at build time and bundled into the APK —
`-PrequireShizuku=true -PrequireVoskModel=true` (as CI passes) makes a build without them fail
instead of shipping a husk. There are no runtime downloads in a shipped build.

## Style

- Kotlin, 4-space indent, UTF-8, LF (see `.editorconfig`). Match the surrounding code's voice:
  comments explain *why*, and they are part of the deliverable here.
- Failures that must never break a reply are swallowed — but through `JarvisLog.warn`, not
  into silence. Cancellation is rethrown, not caught.
- Network reads are bounded (`Bodies.readTextBounded`); URLs are judged by `UrlGuard`; secrets
  are never written to preferences in plaintext (see `AiKeyStore`).
- New pure logic gets a JVM test in the matching suite under `app/src/test` (or
  `engine/src/test` for engine code). If you add a suite, `tools/guard.py` will tell you which
  doc lines to update.

## Pull requests

- One logical change per PR; describe what breaks without it.
- Run the guard and the unit tests before pushing — CI runs both, plus lint.
- If your change touches `AiKeyStore`, `Privacy`, `Archive`, `UrlGuard`, the manifest or the
  guard itself, expect a careful review of the failure modes, not just the happy path.
- Security problems: please follow `SECURITY.md` instead of opening a PR or issue.
