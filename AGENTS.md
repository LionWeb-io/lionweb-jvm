# Guide for coding agents

LionWeb JVM is the Java and Kotlin implementation of the [LionWeb](https://lionweb.io)
specification. It is a set of published libraries used in production: compatibility and conformance
to the specification matter more than the elegance of a change.

This file has what an agent needs to implement or review a change. The details are in:

- [CONTRIBUTING.md](CONTRIBUTING.md): modules, commands, code conventions
- [TESTING.md](TESTING.md): the kinds of tests, and how to choose one
- [SPEC_DEVIATIONS.md](SPEC_DEVIATIONS.md): where we intentionally differ from the specification

## Environment

- Build with JDK 17 or later; prefer 21 or later, because Error Prone does not run on older ones and
  its findings would only show up in CI. Gradle downloads the JDK 11 toolchain if it is missing.
- `npm` must be available: `check` also builds the web UI of `server`.
- The first build needs network access. Functional tests need Docker.
- Always use `./gradlew`, from the root of the repository.

## Commands

| Purpose | Command |
|---------|---------|
| Format the code (Spotless, ktlint) | `./gradlew format` |
| Unit tests of one module | `./gradlew :core:test` |
| One test class | `./gradlew :core:test --tests 'io.lionweb.architecture.ArchitectureTest'` |
| **Required before finishing**: build, unit tests, formatting | `./gradlew check --parallel` |
| Integration tests | `./gradlew :core:integrationTest :client:integrationTest :server:integrationTest :gradle-plugin:integrationTest --parallel --continue` |
| Functional tests (Docker) | `./gradlew functionalTest --parallel` |

While working, run the tests of the module you are changing. Before finishing, run `format` and then
`check`. Also run:

- the integration tests, when changing serialization, validation, the delta protocol, `server` or
  `gradle-plugin`;
- the functional tests, when changing `client`, `extensions`, `client-testing` or `kotlin-client`.

`./gradlew integrationTest` runs only the integration tests of `core`. If something could not be run
(for example because Docker is missing), say so explicitly.

## Dependencies between modules

```mermaid
graph BT
    client --> core
    extensions --> client
    client-testing --> client
    server --> client
    emf --> core
    emf --> emf-builtins
    emf-cli --> emf
    gradle-plugin --> core
    kotlin-core --> core
    kotlin-client --> kotlin-core
    kotlin-client --> extensions
```

Only the main dependencies are shown: all modules except `emf-builtins` depend on `core`. A change in
`core` can break any of them, so run `check` on the whole project. `server`, `emf-cli`, `kotlin-core`
and `kotlin-client` are written in Kotlin, the others in Java.

## Rules

- **Public API.** Do not remove or change public API unless the task asks for it. Prefer adding an
  overload. When a break is needed, mark it as `**Breaking change**` in the changelog.
- **Java 11.** Published libraries must run on Java 11; only `gradle-plugin` targets Java 17.
- **Warnings fail the build.** Fix them. Suppress one only when it cannot be fixed, on the narrowest
  scope and with a reason. Never disable a check globally or turn off `warningsAsErrors` to get a
  green build.
- **Package dependencies in `core`** are restricted by `ArchitectureTest`. If it fails, restructure
  the change first; extend its allow-list only for a dependency that is really intended.
- **Specification.** Behavior follows the LionWeb specification, for all the supported versions
  (2023.1, 2024.1 and 2026.1). Read `SPEC_DEVIATIONS.md` before "fixing" a divergence, and update it
  when adding or removing one.
- **Tests.** A bug fix comes with a test that fails without it, and new public API with at least one
  test. Do not weaken, skip or delete existing tests to make a change pass.
- **Generated code.** Do not edit or commit anything under `build/` or `emf-builtins/src-gen/`.
- **Pinned commits.** Do not change `lionwebServerCommitID` or `lionwebIntegrationTestingCommitID` in
  `gradle.properties` as part of another change.
- **Releases.** Do not change `version` in `gradle.properties`, create tags, or run `release` or
  `publish*` tasks: maintainers do that.
- **Scope.** Make only the change requested. Report unrelated problems instead of fixing them.

## Changelog and documentation

- Add an entry to `CHANGELOG.md` for any change that users or contributors can notice, under the
  version in `gradle.properties` without `-SNAPSHOT`. If that section does not exist, add it at the
  top. Say what changed for the user, and cite the issue (`issue #123`).
- Update the README, the module's README or `TESTING.md` when the change makes them inaccurate.

## Branches, commits and pull requests

- Start from `main`. Name branches `feature/...`, `fix/...` or `chore/...`.
- Write commit messages in the imperative mood, one logical change per commit.
- In the pull request, say what changed, why, and which checks were run. Use `Fixes #123` when it
  resolves an issue.

## Reviewing a change

Check, in this order:

1. The change does what the issue or task asks, and nothing else.
2. It respects the specification in every supported version, and keeps public API and serialized
   formats compatible.
3. The new tests would fail without the change.
4. The rules above hold, including the changelog entry.
5. `./gradlew check --parallel` passes, with the additional tests listed under [Commands](#commands).
