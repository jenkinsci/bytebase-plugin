# Repository Writing Guidelines

- Write documentation and other prose committed or published to Git in English, including commit messages, pull requests, and issues, unless the user explicitly requests another language.

## Project map

- This is a Maven Jenkins HPI plugin. Start with [development guidance](docs/development.md) for source ownership and test suites.
- Production Java is under `src/main/java/io/jenkins/plugins/bytebase`; Jelly and help files mirror their owning classes under `src/main/resources`.
- Use the parent POM and Jenkins BOM in `pom.xml` for dependency versions. The root `Jenkinsfile` is repository CI; `examples/Jenkinsfile` is a consumer example.

## Editing and verification

- Run `python3 -m unittest discover -s scripts` and `python3 scripts/check-harness.py` for the guidance checker and documentation drift. Run `mvn -B -ntp clean verify` for the Jenkins harness, formatting, static analysis, and packaging. Use `mvn -B -ntp spotless:apply` to format Java/POM changes.
- Keep persisted class/package names, data-bound property names, symbols, and Jelly paths compatible. Read [the migration failure note](docs/failures/persisted-configuration.md) before changing these surfaces.
- Tests are grouped by behavior and share package-private fixtures. Keep each test's Jenkins instance and mock server isolated; do not use shared mutable global state or inherited test methods.
- Preserve credential permission/domain checks, POST requirements, workspace boundaries, and quality gates when reorganizing code. Verify changed behavior with the relevant suites, then run the full CI Java matrix.
- Never commit `target/`, `work/`, credentials, private lab bundles, or downloaded release artifacts.

## Release and failure evidence

- Follow [publishing](docs/publishing.md). A green validation workflow alone does not prove a release; see [the CD validation failure note](docs/failures/cd-validation.md).
- Record a recurring or high-risk failure under `docs/failures/`, naming its regression check or concrete manual verification. Link new guidance from this map or the development guide.
- Keep historical lab evidence separate from current CI/release results. A SQL review check does not execute migrations.
