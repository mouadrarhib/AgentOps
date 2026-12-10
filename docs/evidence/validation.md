# Documentation validation

Validation date: December 10, 2026 UTC. Application evidence is anchored to the [measured CI run](ci-cd.md); documentation checks were performed on the working tree.

- Parsed 35 Markdown files (tracked files and both demo pages in the working tree) with Marked 18.4.1. Checked local link and image targets and applicable heading fragments using github-slugger 2.0.0. Checked public URLs over HTTP and verified GitHub Actions run, job, and artifact links against Actions metadata. Local Swagger and Grafana URLs require a running stack and were not opened.
- Reviewed all 15 committed screenshots, verified that the gallery references each once, and confirmed that the README references five distinct screenshots. Checked referenced local image files for valid PNG signatures or SVG XML.
- Parsed all 22 Mermaid blocks with Mermaid 11.17.2 and ran `git diff --check`. Diagram validation checked syntax without rendering.
- Downloaded and inspected Surefire, JaCoCo, and the offline v2 evaluation reports and checked the frontend and publishing logs. No application tests, scans, builds, deployments, or provider requests were rerun locally. The [test report](testing-and-coverage.md#reproduce) records the commands.

The evidence does not establish separate unit/integration coverage percentages, a SonarQube gate result, current live v2 performance, MCP desktop interoperability, or a runtime deployment. Grafana captures show local demo activity; they do not establish dashboard correctness under production load.
