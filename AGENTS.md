# Agent Instructions — Skip Certificate Check Plugin

## Overview
`skip-certificate-check` installs a JVM-wide trust-all `TrustManager` and `HostnameVerifier` when Jenkins starts (`ItemListenerImpl`) so development or air-gapped Jenkins instances can connect to endpoints with self-signed certificates. Because disabling TLS verification is inherently dangerous, keep clear warnings in documentation and never silently weaken security beyond the plugin's explicit scope.

## Build & Verification
Run formatting and full Maven verification before committing:

```bash
mvn spotless:apply clean verify
```

## Coding & Quality Conventions
- **Formatting**: Spotless (`spotless.check.skip=false`) is enforced on Java sources and `pom.xml`. Always run `mvn spotless:apply` after edits.
- **Static analysis**: SpotBugs runs at `Max` effort / `Low` threshold during `verify` and must pass with zero warnings.
- **Maven Enforcer**: JUnit 4 imports, Apache Commons Lang 2, deprecated Stapler APIs, and obsolete dependency overrides are banned.
- **Testing JVM SSL State**: Any test that invokes `ItemListenerImpl.onLoaded()` mutates global JVM SSL defaults (`HttpsURLConnection` / `SSLContext`). Always capture the original defaults in `@BeforeEach` and restore them in `@AfterEach`, and prefer a local embedded `HttpsServer` with a self-signed certificate over any external network call.
- **Releases & Permissions**: Managed via JEP-229 Continuous Delivery (`.github/workflows/cd.yaml`) and `jenkins-infra/repository-permissions-updater`. Do not add maintainer entries to `<developers>` in `pom.xml`.
- **Pull Requests**: Keep each PR focused on a single concern (avoid mixing chores, tests, bugfixes, and docs).
