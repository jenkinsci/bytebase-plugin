# Development and source organization

The plugin uses the standard Maven Jenkins HPI layout. Jenkins extensions and
their Jelly paths are compatibility surfaces; the current production package is
small enough that additional packages or Maven modules would not improve its
boundaries. This is a repository organization choice, not a Jenkins requirement.

## Production boundaries

| Responsibility | Source |
| --- | --- |
| Jenkins data binding, validation, Freestyle/Pipeline adapter and descriptor | [BytebaseBuilder](../src/main/java/io/jenkins/plugins/bytebase/BytebaseBuilder.java) |
| Named connections and global configuration | [BytebaseServer](../src/main/java/io/jenkins/plugins/bytebase/BytebaseServer.java), [BytebaseGlobalConfiguration](../src/main/java/io/jenkins/plugins/bytebase/BytebaseGlobalConfiguration.java) |
| Credential lookup, HTTP authentication, bounded responses and retry policy | [BytebaseClient](../src/main/java/io/jenkins/plugins/bytebase/BytebaseClient.java) |
| SQL review, resource lifecycle, rollout polling and cancellation | [BytebaseRunner](../src/main/java/io/jenkins/plugins/bytebase/BytebaseRunner.java) |
| Workspace paths and SQL collection | [WorkspaceFiles](../src/main/java/io/jenkins/plugins/bytebase/WorkspaceFiles.java) |
| Read-only Oracle/rollout guards | [BytebaseInspection](../src/main/java/io/jenkins/plugins/bytebase/BytebaseInspection.java) |
| Persisted plain-text build reports | [BytebaseResultAction](../src/main/java/io/jenkins/plugins/bytebase/BytebaseResultAction.java) |

Jelly and help resources mirror the owning class below `src/main/resources`.
Do not move persisted classes or fields merely to create a new directory layout;
see [the configuration compatibility failure](failures/persisted-configuration.md).

## Test organization

Each suite uses JUnit Jupiter and `@WithJenkins`, giving each test its own Jenkins
instance. The mock API is created inside try-with-resources and stopped after
each test. No test methods are inherited from a base class.

| Suite | Coverage |
| --- | --- |
| [BytebaseConfigurationTest](../src/test/java/io/jenkins/plugins/bytebase/BytebaseConfigurationTest.java) | Snippet Generator defaults, form permissions/validation, configuration roundtrips and old XML |
| [BytebaseReviewTest](../src/test/java/io/jenkins/plugins/bytebase/BytebaseReviewTest.java) | Agent SQL review, quality gates, report escaping and workspace boundaries |
| [BytebaseRolloutTest](../src/test/java/io/jenkins/plugins/bytebase/BytebaseRolloutTest.java) | Staged execution, existing plans, declarative files, timeout and cancellation |
| [BytebaseCredentialsTest](../src/test/java/io/jenkins/plugins/bytebase/BytebaseCredentialsTest.java) | Account isolation, unavailable credentials and permission/domain-aware selectors |
| [BytebaseClientTest](../src/test/java/io/jenkins/plugins/bytebase/BytebaseClientTest.java) | Access tokens, authentication refresh, retry boundaries, connection tests, proxy and redirects |
| [BytebaseInspectionTest](../src/test/java/io/jenkins/plugins/bytebase/BytebaseInspectionTest.java) | Read-only inspection guards and redaction |
| [BytebaseTestSupport](../src/test/java/io/jenkins/plugins/bytebase/BytebaseTestSupport.java) | Shared constants, fixture builders and mock API; contains no tests |

The HPI plugin also generates injected tests. Keep those enabled. When moving
tests, compare executed method names and outcomes, including the generated
tests; a source method count alone does not prove that discovery still works.

## Commands

Use Java 21 or 25 and Maven. The normal commands are:

```sh
python3 -m unittest discover -s scripts
python3 scripts/check-harness.py
mvn -B -ntp spotless:apply
mvn -B -ntp clean verify
```

For a focused iteration, Maven supports `-Dtest=BytebaseCredentialsTest test` or
another suite above. The full `clean verify` remains the final verification.
The parent POM supplies formatting, static analysis, injected tests, and HPI
packaging; CI tests both JDKs. Do not add a second formatter or suppress existing
checks to get a refactor through CI.

The [guidance check](../scripts/check-harness.py) compares the installation
baseline in README/publishing with the POM and requires a Prevention section in
each failure note. Its regression tests cover metadata drift and valid Markdown
examples. GitHub Actions runs those tests and the check before Maven.

Documentation navigation remains a review responsibility. This script does not
parse Markdown or validate links; it must not reject literal links in examples.

Release validation and publication are separate; see
[the CD validation failure](failures/cd-validation.md). Historical live rollout
evidence is in [live-delivery.md](live-delivery.md). Review-only smoke checks do
not authorize or imply a database rollout.

## Standards used

- [Jenkins plugin development](https://www.jenkins.io/doc/developer/plugin-development/)
- [Jenkins test harness](https://www.jenkins.io/doc/developer/testing/)
- [Persistent objects and XStream compatibility](https://www.jenkins.io/doc/developer/persistence/)
- [Dependencies and class loading](https://www.jenkins.io/doc/developer/plugin-development/dependencies-and-class-loading/)
- [Jelly views](https://www.jenkins.io/doc/developer/views/)
