# Guide for coding agents

LionWeb JVM is the Java and Kotlin implementation of [LionWeb](https://lionweb.io), used in production
on large models. See [CONTRIBUTING.md](CONTRIBUTING.md) for modules and conventions, and
[TESTING.md](TESTING.md) for the kinds of tests.

## Priorities

1. **Performance**, in both speed and memory. This is what matters most.
2. **A simple public API**: obvious and boring.
3. **Compatibility with the LionWeb standard**: important, but it can give way to the first two.

## Performance

- Consider the cost of every change on large models: time, allocations and retained memory.
- On hot paths (serialization, deserialization, validation, node access, the in-memory repository),
  avoid needless allocations, copies and repeated lookups. Stream large data instead of holding it
  all in memory. Caches must be bounded.
- Measure, do not guess. For a change on a hot path, run the relevant JMH benchmark before and after,
  on the same machine, and report time and allocations. Add a benchmark if none covers it. They run
  with `./gradlew :core:jmhBenchmark -PjmhArgs="ChunkValidatorBenchmark -prof gc"` in `core`, and with
  the `:client:jmh` task in `client`.
- Do not accept a slowdown silently. If one is unavoidable, say how large it is and why.
- Outside hot paths, prefer the simpler code.

## Public API

- Keep it as small and simple as possible. Prefer plain classes and methods with obvious names over
  clever abstractions, and do not expose implementation details.
- Annotate the nullability of parameters and return values, with the annotations already used in the
  module.
- Breaking changes are allowed when they make the API better or faster. Mark them as
  `**Breaking change**` in `CHANGELOG.md`, and say what users should do instead.

## LionWeb standard

- Follow the specification by default, in all the supported versions (2023.1, 2024.1, 2026.1).
- Deviations are fine where performance needs them. Document them, with the reason, in
  [SPEC_DEVIATIONS.md](SPEC_DEVIATIONS.md), and read it before "fixing" an existing one.
- Extensions are welcome, to experiment with ideas that could become part of LionWeb or simply to make
  life easier for users. Make clear in the documentation that they are not part of the standard.

## LionWeb Server and integration tests

Moving to newer versions is encouraged. The commits are set in `gradle.properties`:

- `lionwebServerCommitID`: the LionWeb Server used by the functional tests. After changing it, run
  `./gradlew functionalTest` (requires Docker).
- `lionwebIntegrationTestingCommitID`: the shared test data. After changing it, run
  `./gradlew :core:integrationTest :client:integrationTest`, which download the new version.

If a newer version makes tests fail, fix our code or explain the difference; do not skip the tests.

## Before finishing

- Run `./gradlew format`, then `./gradlew check --parallel`. It needs `npm`, and JDK 21 or later
  to also run Error Prone. Compiler warnings fail the build.
- Java 17 is the minimum supported version, for building the project and for using the libraries.
- Add tests for bug fixes and new public API.
- Describe in `CHANGELOG.md` what changes for users.
- Say which checks you ran and which you could not run.
- Leave releases and the project `version` to the maintainers.
