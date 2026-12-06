# AI Agent & Maintainer Fork Contract — `ORNL/osh-core`

This repository is ORNL's maintained fork of upstream OpenSensorHub (`osh-core`) powering the [`ORNL/oscar`](https://github.com/ORNL/oscar) multi-repository composite workspace (`include/osh-core`). It carries mission-critical 50-lane performance, concurrency, security-hardening, JDK 25 LTS, and driver-lifecycle patches that are **not** yet present in upstream `opensensorhub/osh-core`.

Both human maintainers and AI coding agents **must** preserve every OSCAR fork patch below whenever modifying `osh-core` or syncing upstream commits.

> **Default Branch:** The default branch of `ORNL/osh-core` is **`OSCAR`** (not `main` or `master`). Always branch from and target **`OSCAR`**.

---

## 1. Mandatory OSCAR Fork Patches (NEVER Overwrite During Upstream Sync)

Every upstream OpenSensorHub sync **must** verify that none of the following OSCAR patches are dropped, weakened, or reverted:

### 1.1 JDK 25 LTS, Gradle 9.9.3 & Unsafe Removal (`#13`)
- **Build & Runtime (`26e2558a4`, `63c38685e`):** Gradle `9.9.3`, JDK 25 LTS target, zero Gradle 10 deprecations, and removal of deprecated `SecurityManager`, `AccessControlException`, and `finalize()` usages (`OWSServlet`, `ModuleSecurity`, `EventThreadFactory`, `NamedThreadFactory`, `ExecutableProcessImpl`).
- **`SubmissionPublisherRetroflow` (`a410101af`):** Delegates directly to standard `java.util.concurrent.SubmissionPublisher` with zero `sun.misc.Unsafe` references.

### 1.2 Security Hardening (`#14`, `#12`, `a57186b42`, `c2a8a83fd`)
- **`OshLoginService` (`bb9090f82`, C-1):** Requires a verified, valid `X509Certificate[]` on `ServletRequest` matching the presented subject DN before allowing certificate login — **never** bypass password checks on a raw `CN=` username prefix (`TestOshLoginService`).
- **XML / XXE / SSRF Hardening (`bb9090f82`, C-3):** `XMLDocument`, `XMLImplFinder`, `XmlDataParser`, `DOMHelper`, and `HrefResolverXML` route DOM/StAX parsing strictly through hardened JAXP (`disallow-doctype-decl`, external entities/DTD/XInclude disabled, fail-closed `EntityResolver`), block `file://`/`jar://`/`ftp://`/loopback/private/metadata SSRF targets, and disable remote `xlink:href` fetches by default (`TestXmlSecurityHardening`).
- **`HttpServer` CORS Credentials Guard (`bb9090f82` H-8, `c2a8a83fd`):** Configurable `HttpServerConfig.corsAllowedOrigins`; disables `CrossOriginFilter` `allowCredentials` whenever allowed origins are empty or contain wildcard `*` (`TestHttpServer`).
- **`ModuleConfigJsonFile` Permissions & Bounded Backup Rotation (`8de16c8ac` M-10, `3cbb901a5` #12):** Enforces owner-only `0600` POSIX permissions on `config.json` and backups and rotates timestamped `config.json.bak` files to a bounded cap (`TestModuleConfigJsonFile`).
- **XSS & CSAPI Response Hardening (`8de16c8ac` M-12, `5ed777a45` #10, `a57186b42`):** `HttpLogoutWrapper` XSS fix; `DisplayUtils.escapeHtml` inside `DisplayUtils.showErrorDetails` HTML-escaping exception cause chains and dependency messages in Admin UI notifications; `ConSysApiServiceConfig`/`RestApiServlet` option to disable CSAPI HTML responses plus hardened security headers.

### 1.3 ConSys Async Lifecycle, Offset Pushdown & Query Performance (`#2`–`#5`)
- **`FederatedObsStore` Offset Pushdown (`95bb1d32e`, `84d6769f9` #4, `68a24700f` #5):** Pushes offsets past `EmptyObsStore` and empty `InMemoryObsStore` targets to avoid scanning millions of rows on 50-lane pagination (`TestFederatedDatabaseRegistry`), paired with `ICancellableDataStore` (`c458b456d`) and reverse/descending `TemporalFilter` ordering (`bcc5761af`, `ae5ea0bab`, `43edc20b2`).
- **`RestApiServlet` Client-Disconnect Cancellation & Committed-Response Guard (`95bb1d32e`, `f9f5c4375` #2, `68a24700f` #5):** Interrupts cancelled read-only GET tasks when clients disconnect, guards error writes with `resp.isCommitted() || isRequestConnectionClosed(req)`, and downgrades benign client-disconnect EOF exceptions to `DEBUG` (`TestRestApiServletClientDisconnect`).
- **CQL2 Filtering, Pagination & Command Fast-Paths (`13c9c97f7` #3, `0d84a94dc`, `03a3fbcb9`, `3575a5532`, `0b43abd6c`):** CQL2 observation filter parsing with `!=` normalization (`ObsFilter`, `ObsHandler`, `TestObsFilterCql2`), duplicate observation page query elimination (`BaseResourceHandler`, `TestObservations`), `MVObsStoreImpl` cursor-bound preservation (`TestMVObsStore`), `IStreamingControlInterface.submitCommandWithId(...)` fast-path, and microsecond-precision `CommandStatus` default `reportTime`.

### 1.4 Jetty Dispatch, Concurrency, Config Cloning & Driver Lifecycle (`#1`, `#6`, `#8`–`#11`)
- **Jetty Stop-Once-Handled Dispatch (`4508d7c35` #8):** `HttpServer.MutableHandlerList` keeps handlers mutable at runtime while stopping dispatch as soon as `baseRequest.isHandled()` is true, preventing root-path modules/authenticators from re-executing side effects twice (`TestHttpServer`).
- **EventBus / Admin UI Deadlock Fix (`685df292b` #11):** Lock-order inversion fix across `BasicEventHandler`, `WeakEventHandler`, and `DefaultModulePanel` (`TestBasicEventHandlerDeadlock`).
- **`ConfigCloner` JDK 9+ Immutable Collections (`9effe5e44` #11):** Registers fast-cloners for `List.of`/`Set.of`/`Map.of` immutable collections (`TestConfigCloner`).
- **Idempotent In-Memory Store Self-Replace (`5ed777a45` #10, `5f3f2cab2` #9):** `InMemoryCommandStreamStore.put(..., replace=true)` and `InMemoryDataStreamStore.put(...)` allow replacing an existing entry with its own key during metadata/rename updates without tripping duplicate-stream errors.
- **Failed Driver Registration Rollback & Struct Harmonization (`5f3f2cab2` #9, `1d771d60c`, `26daca0c6` #6, `d87cbab7f`):** `SystemDriverTransactionHandler.doFinishRegister` atomically rolls back via idempotent synchronized `doUnregister(false)` on partial failure (preventing orphaned command receiver subscriptions); `DataStreamTransactionHandler` and `CommandStreamTransactionHandler` harmonize `structEquals || structCompatible` and snapshot structures with `copy()` to prevent variable-size array TOCTOU failures (`TestSystemDriverRegistry`); null guard on `AbstractProcessModule` unique ID; `SensorSystem` subsystems clone-race fix; `ModuleRegistry` coordinated shutdown wait fix (`TestModuleRegistry`).
- **Variable-Size SWE Array Resizing (`be2270cca`):** `JsonDataParserGson` assigns `varSizeArray.getElementType().setData(itemData)` when parsing nested variable-sized SWE arrays backed by `DataBlockList`.
- **Admin UI Stability & 11-Locale I18n (`185368761`, `5e933d98a`, `1d34d5ff0`, `f40124478` #1):** Per-entry isolation of custom UI form/panel registration in `AdminUIModule`, long numeric config field handling (`NumericConfigFieldTest`), and 11-locale (`en`/`es`/`fr`/`el`/`zh`/`hi`/`ar`/`bn`/`pt`/`ru`/`ur`, with `ar`/`ur` RTL document direction) `AdminI18n` / `AdminMessages*.properties` / `ConfigMessages*.properties` bundles (`AdminI18nTest`, `ReadmePanelTest`).

---

## 2. Upstream OpenSensorHub Sync Protocol & Verification

1. **Branch from `OSCAR`, never merge blindly:** Fetch upstream OpenSensorHub into a dedicated sync branch created from `origin/OSCAR`. Cherry-pick targeted upstream fixes or rebase carefully, auditing every conflict against Section 1.
2. **Verify locally (CI branch caveat):** `.github/workflows/gradle_build.yml` currently triggers on `master`, not `OSCAR`. Always run standalone `osh-core` regression tests **and** the [`ORNL/oscar`](https://github.com/ORNL/oscar) composite build locally before opening or merging any PR:

```bash
# 1. Standalone osh-core targeted OSCAR-patch regression suite
./gradlew --no-parallel \
  :swe-common-core:test --tests org.vast.xml.TestXmlSecurityHardening \
  :sensorhub-core:test \
    --tests org.sensorhub.api.datastore.obs.TestObsFilterCql2 \
    --tests org.sensorhub.impl.database.registry.TestFederatedDatabaseRegistry \
    --tests org.sensorhub.impl.event.TestBasicEventHandlerDeadlock \
    --tests org.sensorhub.impl.module.TestModuleConfigJsonFile \
    --tests org.sensorhub.impl.module.TestModuleRegistry \
    --tests org.sensorhub.impl.service.TestHttpServer \
    --tests org.sensorhub.impl.service.TestOshLoginService \
    --tests org.sensorhub.impl.system.TestSystemDriverRegistry \
    --tests org.sensorhub.utils.TestConfigCloner \
  :sensorhub-datastore-h2:test --tests org.sensorhub.impl.datastore.h2.TestMVObsStore \
  :sensorhub-service-consys:test \
    --tests org.sensorhub.impl.service.consys.TestObservations \
    --tests org.sensorhub.impl.service.consys.TestRestApiServletClientDisconnect \
  :sensorhub-webui-core:test \
    --tests org.sensorhub.ui.AdminI18nTest \
    --tests org.sensorhub.ui.ReadmePanelTest \
    --tests org.sensorhub.ui.NumericConfigFieldTest

# 2. From the parent ORNL/oscar composite workspace (with include/osh-core checked out to this branch)
./gradlew assemble -x osgi
```

3. **Strict Repository Sanitization:** Never commit private RFC 1918 lab IP addresses, internal hostnames, tailnet domains, credentials, tokens, or secrets in code, tests, docs, or comments. Use RFC 5737 documentation IPs and `*.example.org` placeholders only.
