# Bytebase releases

Bytebase is hosted at [jenkinsci/bytebase-plugin](https://github.com/jenkinsci/bytebase-plugin).
[Hosting request #5434](https://github.com/jenkins-infra/repository-permissions-updater/issues/5434)
is complete, and [release permissions #5487](https://github.com/jenkins-infra/repository-permissions-updater/pull/5487)
was merged on 2026-11-27. The canonical repository is independent of the original
personal repository.

## Release configuration

| Item | Value |
| --- | --- |
| Plugin ID / artifactId | `bytebase` |
| Maven groupId | `io.jenkins.plugins` |
| Repository | `jenkinsci/bytebase-plugin` |
| Default / release branch | `master` |
| Maintainer GitHub / Jenkins community account | `longhn0710` |
| Release method | JEP-229, manually dispatched GitHub Actions |
| Development version | `999999-SNAPSHOT` |
| Release version | `N.v<commit>`, generated from Git history |
| Minimum Jenkins version | `2.555.3` |
| Build matrix | Java 21 and 25 |

The [CD workflow](../.github/workflows/cd.yaml) uses the official Jenkins reusable
workflow. It defaults to validation only, permits releases only from `master` in
the canonical repository, and serializes invocations. It deliberately has no
`check_run` trigger: merging a PR does not automatically publish a release.

The POM, `.mvn/extensions.xml`, and `.mvn/maven.config` already configure automatic
versioning. Do not create a manual `1.0` tag, use `maven-release-plugin`, or deploy
from a developer machine. Follow the
[official CD guide](https://www.jenkins.io/doc/developer/publishing/releasing-cd/)
when changing this configuration. Changes enabling CD require Hosting Team review;
hosting and the existing CD permission grant are recorded above.

Jenkins infrastructure provisions `MAVEN_USERNAME` and `MAVEN_TOKEN` as repository
Actions secrets. Both were present on 2026-11-29. Do not copy personal credentials
or lab Jenkins credentials into the workflow. If infrastructure secrets are
missing or invalid, follow the official guide's troubleshooting procedure.

## First release and subsequent releases

1. Merge reviewed changes into `master`. Confirm the **Jenkins** check from
   `ci.jenkins.io` succeeds on that exact commit, including the Java 21/25 matrix.
   GitHub Actions builds alone do not satisfy the reusable CD workflow's gate.
2. Open [Release plugin](https://github.com/jenkinsci/bytebase-plugin/actions/workflows/cd.yaml),
   choose `master`, leave `validate_only` checked, and run the workflow.
3. Inspect the validation summary and draft release notes. Validation creates or
   updates the `next` draft but does not upload a plugin. Confirm the expected
   Jenkins CI status and release contents before continuing.
4. Run the same workflow on `master` with `validate_only` unchecked. Inspect both
   the validation and release jobs; a successful validation with a skipped release
   job is not a published release. Manual dispatch does not require an interesting
   PR label. Do not dispatch again while a release is in progress.
5. Confirm the generated GitHub release/tag and matching version in
   [Artifactory metadata](https://repo.jenkins-ci.org/releases/io/jenkins/plugins/bytebase/maven-metadata.xml).
   Published versions cannot be overwritten. Fixes require another commit and release.
6. Allow the Jenkins distribution metadata to refresh, then verify the plugin in
   the Update Center and Plugin Manager as described below. Do not claim the
   plugin is installable from the Update Center until its metadata is present.

CLI equivalents (authenticated GitHub CLI with repository access):

```sh
gh workflow run cd.yaml --repo jenkinsci/bytebase-plugin --ref master -f validate_only=true
gh run list --repo jenkinsci/bytebase-plugin --workflow cd.yaml
# After reviewing the completed validation and draft:
gh workflow run cd.yaml --repo jenkinsci/bytebase-plugin --ref master -f validate_only=false
```

## Update Center and Plugin Manager verification

Check [the plugin page](https://plugins.jenkins.io/bytebase/) and the `bytebase`
entry in [Update Center JSON](https://updates.jenkins.io/current/update-center.actual.json).
Its version, required Jenkins version, dependencies, and download URL should agree
with the published artifact. Metadata propagation can lag behind Artifactory.

The catalog API and HTML plugin page update separately. The
[plugin site build](https://github.com/jenkins-infra/plugin-site/blob/main/Jenkinsfile)
is scheduled every three hours. A new release can therefore be installable from
Update Center before its HTML page exists. Check the actual page response as well
as [catalog API metadata](https://plugins.jenkins.io/api/plugin/bytebase); a working
API alone does not prove the HTML page is available. Do not republish the same
plugin just to refresh the website.

On a Jenkins controller running **2.555.3 or newer** with Java 21 or 25:

1. Go to **Manage Jenkins → Plugins → Advanced settings** and refresh the update
   information using the official Jenkins Update Center.
2. Under **Available plugins**, search for **Bytebase** and verify the expected
   version. If already installed, inspect **Installed plugins** or **Updates**.
3. Install the plugin and its dependencies, restart if requested, and confirm it
   is enabled without failed dependency or loading messages.
4. Confirm **Manage Jenkins → System → Bytebase** is available and that the Pipeline
   Snippet Generator offers `bytebase`. Follow the [README](../README.md) to configure
   a connection and test authentication against a Bytebase instance.

An older Jenkins baseline, stale metadata, or a custom Update Center can prevent
listing even after publication. Artifact availability and a live Plugin Manager
installation are separate checks; record which checks were actually completed.

## First official release verification — 2026-11-29

The first official version is
[`17.v8c6d3fa_b_6f17`](https://github.com/jenkinsci/bytebase-plugin/releases/tag/17.v8c6d3fa_b_6f17),
built from `8c6d3fab6f17dc9aa47c7ed96b2c5ff601cd5de8`.

| Check | Evidence / result |
| --- | --- |
| GitHub Actions Java 21/25 | [Build passed](https://github.com/jenkinsci/bytebase-plugin/actions/runs/46277682399); each JDK ran 28 tests, 0 failures/errors, 1 skipped localization test |
| Jenkins CI on the released commit | [Jenkins checks passed](https://github.com/jenkinsci/bytebase-plugin/commit/8c6d3fab6f17dc9aa47c7ed96b2c5ff601cd5de8/checks), including Java 21/25 |
| CD validation | [Validation passed](https://github.com/jenkinsci/bytebase-plugin/actions/runs/46278059646) with `CI_STATUS: success`; release correctly skipped in validation mode |
| Publication | [Release workflow passed](https://github.com/jenkinsci/bytebase-plugin/actions/runs/46278130765); GitHub tag and Artifactory metadata match the version above |
| Artifact integrity | HPI SHA-256: `14fb13e5f435431e6d9fcf8302e955fb3dd8a74cd85077bc88582a3e5eaea83d`; matches Artifactory and Update Center metadata |
| Official Update Center | `bytebase` entry present, requires Jenkins `2.555.3`, with the expected version, download URL, and three mandatory dependencies |
| Plugin catalog API | At the 2026-11-29 16:09 UTC check, returned the official version and rendered README from the canonical repository |
| Lab Plugin Manager | Jenkins `2.568.3` reports the official version active/enabled, no failed plugins, and no pending restart |
| Existing configuration | Both saved Bytebase connections preserved; configuration XML matches the pre-upgrade backup; both connection tests succeeded against Bytebase `3.22.1` |
| Existing Freestyle job | [SQL review #4 passed](https://jenkins.apps.drgdevlab.com/job/bytebase-plugin-poc/job/native-sql-check-freestyle/4/) without resaving its plugin configuration |
| Pipeline | [Official release verification #2 passed](https://jenkins.apps.drgdevlab.com/job/bytebase-plugin-poc/job/official-release-verification/2/) reviews SQL with `FAIL_ON_ERROR` and archives its report |

The lab was initially upgraded by uploading the official Artifactory HPI while
Update Center metadata was propagating. After a safe restart, the controller's
refreshed official Update Center also resolved the same version and download URL.
The installed Plugin Manager page was verified over authenticated HTTP/API;
browser rendering was not tested because browser automation was unavailable.

The Pipeline's first review was rejected for missing table/column comments, and
its failure report was preserved. The fixture was then corrected to satisfy the
existing Bytebase policies; the quality gate and server policies were not relaxed.
These checks call SQL review only and do not execute the reviewed SQL on a database.
The earlier live rollout evidence remains in [live-delivery.md](live-delivery.md).

### Security verification

The [Jenkins Security Scan on the released commit](https://github.com/jenkinsci/bytebase-plugin/actions/runs/46277682729)
completed successfully. Its uploaded analysis reports 9 rules, 0 findings, and no
analysis error or warning. GitHub Code Scanning, Dependabot, and secret scanning
reported 0 alerts on 2026-11-29. No alerts were suppressed or dismissed to obtain
that result. Dependabot security updates and secret scanning push protection are
enabled on the canonical repository.

This records automated scan coverage and observed results, not a claim that the
plugin has no vulnerabilities. Report suspected vulnerabilities through the
[Jenkins security reporting process](https://www.jenkins.io/security/reporting/).
