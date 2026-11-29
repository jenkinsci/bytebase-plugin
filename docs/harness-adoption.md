# Harness engineering adoption — 2026-11-29

This change applies the repository-level
[Harness Engineering skill from GitHub](https://github.com/github/awesome-copilot/blob/93fc8b9ee3ef56b9b5e7261e6ce92d314cb2c1cf/skills/harness-engineering/SKILL.md).
The repository, its existing Jenkins parent POM, and its test harness remain the
source of truth.

## Findings and changes

The Maven/Java/Jelly layout already followed Jenkins conventions. Production
code already separates Jenkins adapters, HTTP transport, workspace access,
rollout orchestration, and inspection. No production classes, bound fields,
symbols, dependency versions, or view paths were changed.

The gaps were repository navigation and test maintenance: `AGENTS.md` contained
only writing rules, and one 1,004-line suite mixed 20 tests with its mock API.

- [AGENTS.md](../AGENTS.md) now maps the project, verification commands,
  compatibility boundaries and release evidence.
- [Development guidance](development.md) maps production ownership and the six
  behavior-focused test suites. Their package-private fixture helper contains
  no tests and no shared mutable global state.
- [The guidance checker](../scripts/check-harness.py) detects installation
  baseline drift, dangling local documentation links and missing failure
  prevention notes. The existing GitHub build workflow runs it before Maven.
- [The persisted-configuration note](failures/persisted-configuration.md)
  connects the old Freestyle upgrade failure to its existing regression test.
- [The CD validation note](failures/cd-validation.md) explains the observed
  green-but-skipped validation run and the external release evidence to inspect.

The new suite grouping is a maintenance choice, not a mandatory Jenkins naming
scheme. Tests remain under the original package, with per-method Jenkins
isolation and per-test mock-server lifetime.

## Verification and evaluation

The migration comparison verified that all 20 original test method names and
bodies were preserved, ignoring whitespace added by the formatter. Executed
test names and outcomes must also be checked in Surefire reports; inventory
comparison is not a substitute for running the harness.

| Command / check | Evidence |
| --- | --- |
| `mvn -B -ntp spotless:apply` | Java/POM formatter completed successfully, using temporary local Maven repository-order settings |
| `python3 scripts/check-harness.py` | Passed on the repository |
| Guidance-check negative scenarios | Rejected a wrong installation baseline, a deleted linked source file and a failure note without Prevention in a temporary copy; passed again after restoration |
| `actionlint .github/workflows/*.y*ml` | Passed |
| `git diff --check` | Passed |
| `mvn -B -ntp clean verify` | Full verification runs in the existing Java 21/25 GitHub Actions and Jenkins CI; inspect the change's commit checks and Surefire reports before merge |

The skill is installed locally for agent discovery. Contributors do not need to
install it to run the checked-in commands. No additional runtime dependency or
automatic release trigger was introduced.

Future effectiveness is measured by whether source links remain navigable,
installation instructions agree with the POM, failure notes identify a real
prevention mechanism, and the existing behavior tests continue to execute on
both JDKs. This harness does not certify the absence of vulnerabilities.
