---
name: backend-tests
description: Run the P2Picks backend (Gradle/Spring Boot) tests on this Mac with the project-local JDK 21. Use whenever backend Java code changes, before calling backend work done, or when a Gradle test run fails to start.
---

# Running backend tests

The backend needs Java 21. The repo has a project-local JDK and Gradle home
under `backend/.tools/`, set up as `docs/site/backend.md` describes.

## Environment

Run from `backend/`, in the same shell command as Gradle (shell state doesn't
carry between commands):

```sh
cd backend && export JAVA_HOME="$PWD/.tools/jdk-21/Contents/Home" PATH="$PWD/.tools/jdk-21/Contents/Home/bin:$PATH" GRADLE_USER_HOME="$PWD/.tools/gradle" && ./gradlew <task>
```

If `backend/.tools/jdk-21` is missing, follow the setup in
`docs/site/backend.md`. Don't fall back to a Dockerized JDK: the
Testcontainers need the host's Docker.

## Picking the scope

| Change | Task |
| --- | --- |
| One class | `./gradlew :app:test --tests 'com.p2picks.app.<pkg>.<Class>'` |
| One feature package | `./gradlew :app:test --tests 'com.p2picks.app.<pkg>.*'` |
| Before calling work done | `./gradlew test -PdocsPrebuilt=true` (all projects, about 4 minutes) |
| Client ↔ backend contract | `PVPICKS_FRONTEND_INTEGRATION=true ./gradlew :app:test --rerun --tests '*FrontendIntegrationTest'` (see `docs/site/frontend.md`) |

`-PdocsPrebuilt=true` reuses `docs/site/.vitepress/dist` instead of
rebuilding the docs. Run the full suite in the background when it's long.

## Rules that the tests enforce

- `EndpointCoverageTest` fails when a served endpoint is missing from
  `backend/api/openapi.yaml`, or when a write endpoint has neither a
  `RateLimits` rule nor a `RateLimits.EXEMPT` entry.
- Integration tests extend `IntegrationTestSupport`, which shares one Spring
  context. Don't change the context configuration in a subclass, because that
  starts a second context.
- Test classes live in the same package as the code they cover.

## Reporting

Report pass/fail counts. On failure, show the first failing test's assertion
and stack trace from `app/build/reports/tests/test/` or the Gradle output,
then fix it or say why not.
