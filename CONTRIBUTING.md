# Contributing

1. Keep changes scoped and document behavior changes.
2. Never add API keys, signing keys, personal data, or device-specific secrets.
3. Add regression tests for provider routing and policy decisions.
4. Keep network-dependent tests separate from deterministic unit tests.
5. Verify with:

```bash
gradle :app:testDebugUnitTest :app:assembleDebug
```

6. Do not implement permission bypasses, hidden monitoring, or silent sensitive actions.
7. Update README, ARCHITECTURE, and ROADMAP when feature status changes.
