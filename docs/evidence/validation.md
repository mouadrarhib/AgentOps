# Documentation validation

Audit date: December 10, 2026 UTC. Application evidence is anchored to the [measured CI run](ci-cd.md); documentation checks were performed on the working tree.

- Parsed 33 tracked and new Markdown files with Marked 18.4.1; all 320 local links and image references passed target checks (including directories) and applicable Markdown heading-fragment checks using github-slugger 2.0.0. Unrelated untracked workspace notes were excluded.
- Parsed all 21 Mermaid blocks with Mermaid 11.17.2. This was syntax validation, not diagram rendering or visual testing.
- Checked Git whitespace and reviewed the preserved live JSON fields and text values against the source artifact. No raw CI logs or provider payloads were added.
- Reviewed test source and inspected existing CI execution evidence. No application tests, scans, builds, deployments or provider requests were rerun locally. The [test report](testing-and-coverage.md#reproduce) records the commands.

The checked-in evidence does not establish separate unit/integration coverage percentages, SonarQube results, a live-run commit or execution timestamp, desktop interoperability, a working dashboard, or runtime deployment. Local Surefire files lacked reliable commit provenance and included a stale suite absent from tracked source; measured totals use CI artifacts instead.
