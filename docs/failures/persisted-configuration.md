# Persisted configuration must survive an upgrade

## Summary

The private PoC's Freestyle build #2 failed after new inspection fields were
introduced. Existing job XML did not contain those fields. The fix was verified
without resaving the job in Freestyle build #3.

## Root cause

XStream loads saved fields without invoking field initializers. New fields can
therefore be null in older configuration even when new Java instances have
defaults. Moving a class or renaming a bound property can also invalidate its
saved XML or Jenkins view path.

## Prevention

Preserve persisted identities during organizational changes. When adding fields,
consider old XML explicitly and use migration defaults where needed.
`jobsSavedBeforeInspectionFieldsRemainExecutable` in
[BytebaseConfigurationTest](../../src/test/java/io/jenkins/plugins/bytebase/BytebaseConfigurationTest.java)
removes the new fields from saved XML, reloads it, and executes the old job.
Run that suite and the full Maven verification before merging such changes.

## Evidence

- [Historical lab evidence](../live-delivery.md)
- [Builder migration defaults](../../src/main/java/io/jenkins/plugins/bytebase/BytebaseBuilder.java)
- [Jenkins persistence guidance](https://www.jenkins.io/doc/developer/persistence/)
