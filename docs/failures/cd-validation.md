# A green CD validation is not proof of publication

## Summary

The first validation attempt after the hosting setup completed successfully while
Jenkins CI on the merge commit was still pending. It created no release.

## Root cause

The Jenkins reusable workflow reports CI eligibility as a result. Its validation
job can complete successfully with `CI_STATUS: failed`; drafting and publication
are then skipped. Validation-only mode also deliberately skips publication when
CI succeeds.

## Prevention

Before publishing, verify a successful Jenkins check on the exact canonical
`master` commit, then inspect the validation summary and Release Drafter step.
After publication, verify the release job, GitHub tag, Artifactory version and
Update Center metadata. Follow [the publishing procedure](../publishing.md).

This remains a release-time check of external state. A local script cannot prove
that an asynchronous remote job has published an artifact. The existing Jenkins
CI gate in [the CD workflow](../../.github/workflows/cd.yaml) remains enabled.

## Evidence

- [Early validation: publication skipped](https://github.com/jenkinsci/bytebase-plugin/actions/runs/46277686781)
- [Validation after Jenkins passed](https://github.com/jenkinsci/bytebase-plugin/actions/runs/46278059646)
- [Successful first publication](https://github.com/jenkinsci/bytebase-plugin/actions/runs/46278130765)
