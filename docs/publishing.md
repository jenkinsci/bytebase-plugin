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

## Verification before the first release

On 2026-11-29, the canonical `master` commit was
`2b0577362f3ee8e047cad74ad78689889537c30a` and its
[Jenkins build #1](https://ci.jenkins.io/job/Plugins/job/bytebase-plugin/job/master/1/)
reported success. No GitHub release, Artifactory release metadata, or `bytebase`
Update Center entry existed at that point. This is a historical baseline, not the
current release status; use the links above for current results.
