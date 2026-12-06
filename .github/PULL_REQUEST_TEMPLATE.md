## Summary
<!-- Concise explanation of the fix, enhancement, or upstream OpenSensorHub sync and why it is needed for OSCAR. -->

## Related Issues / Coordinated PRs
<!-- Link tracking issues or coordinated PRs in ORNL/oscar, ORNL/osh-addons, or ORNL/osh-oakridge-modules. -->
- Tracking Issue:
- Coordinated `ORNL/oscar` / submodule PR (if cross-repo):

## OSCAR Fork-Safety Checklist
Target branch MUST be **`OSCAR`**. Verify against [`AGENTS.md`](../AGENTS.md) before marking Ready for Review:

- [ ] **JDK 25 / Gradle 9.9.3 & Security Hardening Intact:** Preserves JDK 25 / Gradle 9.9.3 compatibility, `SubmissionPublisherRetroflow` (zero `sun.misc.Unsafe`), `OshLoginService` X.509 certificate verification, hardened JAXP/StAX XML/XXE/SSRF defenses, `HttpServer` wildcard CORS credentials guard, `ModuleConfigJsonFile` `0600` + bounded backup rotation, `HttpLogoutWrapper` XSS fix, and `DisplayUtils.escapeHtml`.
- [ ] **ConSys Async & 50-Lane Pagination Patches Intact:** Preserves `FederatedObsStore` offset pushdown past `EmptyObsStore`/`InMemoryObsStore`, `RestApiServlet` client-disconnect cancellation + committed-response guards + EOF `DEBUG` downgrade, CQL2 `!=` filter normalization, `ICancellableDataStore`, descending `TemporalFilter`, and `submitCommandWithId`.
- [ ] **Jetty Dispatch, Concurrency & Driver Lifecycle Patches Intact:** Preserves `HttpServer.MutableHandlerList` stop-once-handled dispatch, `BasicEventHandler`/`WeakEventHandler`/`DefaultModulePanel` deadlock fix, `ConfigCloner` JDK 9+ immutable collection cloners, `InMemoryCommandStreamStore`/`InMemoryDataStreamStore` self-replace, `SystemDriverTransactionHandler` rollback + struct harmonization, `JsonDataParserGson` nested variable-size SWE array handling, and 4-locale `ConfigMessages*.properties` bundles.
- [ ] **Upstream Sync Audited (if applicable):** No upstream `opensensorhub/osh-core` merge/cherry-pick silently overwrote any OSCAR patch listed in `AGENTS.md` Section 1.
- [ ] **Sanitization:** Zero private RFC 1918 lab IPs, internal hostnames, tailnet domains, credentials, or secrets in code, tests, docs, or comments.

## Verification
<!-- Note: .github/workflows/gradle_build.yml currently filters on 'master', so local verification output is required for OSCAR-branch PRs. -->
- [ ] Standalone `osh-core` OSCAR-patch regression suite passes (`AGENTS.md` Section 2)
- [ ] Parent `ORNL/oscar` composite build (`./gradlew assemble -x osgi`) succeeds cleanly
