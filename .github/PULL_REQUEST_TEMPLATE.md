## What this changes and why

## Checklist

- [ ] `python3 tools/guard.py` passes (docs numbers updated if suites/actions/version changed)
- [ ] `./gradlew testDebugUnitTest` passes; new pure logic has unit tests
- [ ] No new unbounded network read, unvalidated URL, or plaintext secret
- [ ] `:engine` still has no `import android.`/`androidx.`
- [ ] Failure paths stay forgiving but visible (`JarvisLog.warn`, cancellation rethrown)
