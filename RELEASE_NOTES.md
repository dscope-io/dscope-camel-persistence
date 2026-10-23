# Release Notes

## v1.4.0 (2026-09-12)

- Updated the parent and all module artifact versions to `1.4.0`.
- Updated Apache Camel to `4.22.0`, IC4J Camel to `0.8.5`, Jackson to `2.22.2`, JUnit to `6.1.3`, Jedis to `8.0.1`, HikariCP to `7.1.0`, and SLF4J Simple to `2.0.19`.
- Updated Maven Compiler Plugin to `3.16.0` and Maven Surefire Plugin to `3.6.0`.

## Unreleased

### Documentation
- Refreshed build/test/install guidance in `README.md` to use the verified reactor command: `mvn clean test install`.
- Added a developer command quick-reference section in `README.md`.
- Updated third-party integration docs to recommend test-verified local install flow before consuming local artifacts.

## v1.3.1 (2026-06-13)

### Highlights
- Updated release version from `1.3.0` to `1.3.1` across root and module POMs.
- Updated consumer dependency examples in `README.md` and integration docs to `1.3.1`.

### Modules in this release
- `io.dscope.camel:camel-persistence:1.3.1` (parent POM)
- `io.dscope.camel:camel-persistence-core:1.3.1`
- `io.dscope.camel:camel-persistence-testkit:1.3.1`
- `io.dscope.camel:camel-persistence-redis:1.3.1`
- `io.dscope.camel:camel-persistence-jdbc:1.3.1`
- `io.dscope.camel:camel-persistence-ic4j:1.3.1`

### Validation
- Reactor clean test and local Maven install completed successfully with `mvn clean test install`.
- Maven Central deployment completed successfully with `scripts/deploy-central.sh`; deployment ID `9b1d3535-44f7-4661-9684-3ae513ad8be4` was validated by Central Portal.
- Redis contract tests were skipped because Redis was not reachable at `redis://localhost:6379`.

## v1.3.0 (2026-05-03)

### Highlights
- Updated release version from `1.2.0` to `1.3.0` across root and module POMs.
- Updated Apache Camel dependencies from `4.15.0` to `4.20.0`.
- Updated IC4J Camel dependency from `0.8.1` to `0.8.2`.
- Added IC4J/ICP persistence implementation, reference Candid/Motoko canister resources, and IC4J configuration documentation.

### Modules in this release
- `io.dscope.camel:camel-persistence:1.3.0` (parent POM)
- `io.dscope.camel:camel-persistence-core:1.3.0`
- `io.dscope.camel:camel-persistence-testkit:1.3.0`
- `io.dscope.camel:camel-persistence-redis:1.3.0`
- `io.dscope.camel:camel-persistence-jdbc:1.3.0`
- `io.dscope.camel:camel-persistence-ic4j:1.3.0`

### Validation
- Clean reactor test completed successfully with `mvn clean test`.
- Local Maven install completed successfully with `mvn clean install`.
- Redis contract tests passed against local Redis at `redis://localhost:6379`.

## v1.2.0 (2026-05-01)

### Highlights
- Updated release version from `1.1.0` to `1.2.0` across root and module POMs.
- Updated consumer dependency examples in `README.md` and integration docs to `1.2.0`.
- Documented `redis_ic4j` as the Redis-primary composite backend value for IC4J.

### Modules in this release
- `io.dscope.camel:camel-persistence:1.2.0` (parent POM)
- `io.dscope.camel:camel-persistence-core:1.2.0`
- `io.dscope.camel:camel-persistence-testkit:1.2.0`
- `io.dscope.camel:camel-persistence-redis:1.2.0`
- `io.dscope.camel:camel-persistence-jdbc:1.2.0`
- `io.dscope.camel:camel-persistence-ic4j:1.2.0`

### Validation
- Reactor clean test completed successfully with `mvn clean test`.
- Artifacts were installed to the local Maven repository with `mvn install`.
- Redis contract tests passed against local Redis at `redis://localhost:6379`.

## v1.1.0 (2026-02-20)

### Highlights
- Updated release version from `1.0.2` to `1.1.0` across root and module POMs.
- Added composite persistence backend mode `redis_jdbc` (Redis primary, JDBC fallback/source of truth).
- Updated consumer dependency examples in `README.md` to `1.1.0`.

### Modules in this release
- `io.dscope.camel:camel-persistence:1.1.0` (parent POM)
- `io.dscope.camel:camel-persistence-core:1.1.0`
- `io.dscope.camel:camel-persistence-testkit:1.1.0`
- `io.dscope.camel:camel-persistence-redis:1.1.0`
- `io.dscope.camel:camel-persistence-jdbc:1.1.0`
- `io.dscope.camel:camel-persistence-ic4j:1.1.0`

### Validation
- Core module tests passed for composite store behavior and backend parsing.
- `REDIS_JDBC` fallback behavior validated with unit tests.

### Notes
- Publish this version with the standard Central flow before sharing dependency coordinates.

## v1.0.2 (2026-02-20)

### Highlights
- Updated release version from `1.0.0` to `1.0.2` across root and module POMs.
- Corrected Maven Central deployment identity to canonical root artifact: `io.dscope.camel:camel-persistence`.
- Updated consumer dependency examples in `README.md` to `1.0.2`.

### Modules in this release
- `io.dscope.camel:camel-persistence:1.0.2` (parent POM)
- `io.dscope.camel:camel-persistence-core:1.0.2`
- `io.dscope.camel:camel-persistence-testkit:1.0.2`
- `io.dscope.camel:camel-persistence-redis:1.0.2`
- `io.dscope.camel:camel-persistence-jdbc:1.0.2`
- `io.dscope.camel:camel-persistence-ic4j:1.0.2`

### Validation
- Reactor build completed successfully with Central release deploy flow.
- Sonatype Central deployment validated successfully with deployment ID:
	- `8411f557-df12-4fe8-b204-e59224630f2c`
- Deployment name used:
	- `io.dscope.camel:camel-persistence:1.0.2`

### Notes
- Maven Central search indexing may take additional time after validation/publish.

## v1.0.0 (2026-02-18)

### Highlights
- Promoted Camel Persistence modules to stable `1.0.0`.
- Updated root and module parent Maven versions from `0.1.0-SNAPSHOT` to `1.0.0`.

### Modules in this release
- `io.dscope.camel:camel-persistence:1.0.0` (parent POM)
- `io.dscope.camel:camel-persistence-core:1.0.0`
- `io.dscope.camel:camel-persistence-testkit:1.0.0`
- `io.dscope.camel:camel-persistence-redis:1.0.0`
- `io.dscope.camel:camel-persistence-jdbc:1.0.0`
- `io.dscope.camel:camel-persistence-ic4j:1.0.0`

### Validation
- Reactor build completed successfully with `mvn clean install`.
- Artifacts were installed to local Maven repository (`~/.m2/repository`).

### Notes
- This is a release draft and can be copied into a GitHub/GitLab release description.
