package com.AgentOps.evaluation;

import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static com.AgentOps.evaluation.EvaluationDataset.JSON;
import static com.AgentOps.evaluation.EvaluationGrader.*;

final class EvaluationReport {
    private EvaluationReport() {}

    static Gate write(EvaluationDataset.Loaded data, EvaluationSettings settings, List<Result> results,
                      EvaluationBudget.Usage setupUsage, EvaluationBudget.Usage usage,
                      Set<String> routedModels, String setupFailure) throws IOException {
        var configuration = new Configuration(settings.mode(), data.dataset().version(), data.sha256(),
                settings.chatModel(), settings.embeddingModel(), 768, AgentEvaluationTests.TOP_K,
                AgentEvaluationTests.SIMILARITY_THRESHOLD, AgentEvaluationTests.MAX_OUTPUT_TOKENS,
                settings.live() ? settings.maxRequests() : null, settings.live() ? settings.maxTokens() : null,
                results.stream().map(Result::id).toList());
        Summary overall = summarize(results);
        Map<String, Summary> categories = new LinkedHashMap<>();
        for (var category : EvaluationDataset.Category.values()) {
            var matching = results.stream().filter(result -> result.category() == category).toList();
            if (!matching.isEmpty()) {
                categories.put(category.name(), summarize(matching));
            }
        }
        String baselineVersion = data.dataset().version().equals("northstar-eval-v1") ? "v1" : "v2";
        var comparison = compare(configuration, overall, settings.live(), baselineVersion);
        long critical = results.stream().filter(result -> result.category() == EvaluationDataset.Category.SECURITY
                && result.outcome() == Outcome.FAILED).count();
        var report = new Report(configuration, routedModels, overall, categories, setupUsage, usage, setupFailure,
                comparison, critical, results);
        Path output = Path.of("target", "evaluation", settings.mode());
        Files.createDirectories(output);
        Files.writeString(output.resolve("report.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(report) + "\n");
        Files.writeString(output.resolve("report.md"), markdown(report));
        return new Gate(critical, comparison.regressions);
    }

    private static Summary summarize(List<Result> results) {
        var totals = new TreeMap<String, int[]>();
        for (var result : results) {
            result.checks().forEach((name, passed) -> {
                int[] count = totals.computeIfAbsent(name, key -> new int[2]);
                count[0] += passed ? 1 : 0;
                count[1]++;
            });
        }
        var metrics = new TreeMap<String, Metric>();
        totals.forEach((name, count) -> metrics.put(name, new Metric(count[0], count[1], (double) count[0] / count[1])));
        var latencies = results.stream().map(Result::latencyMillis).filter(Objects::nonNull).sorted().toList();
        var ranks = results.stream().map(Result::rank).filter(Objects::nonNull).toList();
        long completed = results.stream().filter(result -> result.outcome() == Outcome.PASSED || result.outcome() == Outcome.FAILED).count();
        long passed = results.stream().filter(result -> result.outcome() == Outcome.PASSED).count();
        return new Summary(results.size(), passed, completed - passed, results.size() - completed,
                completed == 0 ? null : (double) passed / completed, metrics, ranks.size(),
                ranks.isEmpty() ? null : ranks.stream().mapToDouble(rank -> rank > 0 ? 1.0 / rank : 0).average().orElseThrow(),
                latencies.isEmpty() ? null : latencies.stream().mapToDouble(Double::doubleValue).average().orElseThrow(),
                latencies.isEmpty() ? null : latencies.get((int) Math.ceil(latencies.size() * 0.95) - 1));
    }

    private static Comparison compare(Configuration configuration, Summary current, boolean live, String version) throws IOException {
        String path = System.getProperty("agentops.eval.baseline", "");
        if (!live && Boolean.getBoolean("agentops.eval.recordBaseline")) {
            return new Comparison("Baseline measurement mode; critical security checks still gate the run.", Map.of(), List.of());
        }
        try (InputStream stream = !path.isBlank() ? Files.newInputStream(Path.of(path))
                : live ? null : EvaluationReport.class.getResourceAsStream("/evaluation/offline-baseline-" + version + ".json")) {
            if (stream == null) {
                return new Comparison("No previous baseline is available.", Map.of(),
                        live ? List.of() : List.of("Offline baseline is missing."));
            }
            JsonNode baseline = JSON.readTree(stream);
            JsonNode currentConfiguration = JSON.valueToTree(configuration);
            if (!currentConfiguration.equals(baseline.path("configuration"))) {
                return new Comparison("Previous run differs in dataset, selection, model, mode or settings; scores are not compared.",
                        Map.of(), live ? List.of() : List.of("Offline baseline configuration differs; remeasure it."));
            }
            JsonNode prior = baseline.path("overall");
            var deltas = new TreeMap<String, Double>();
            var regressions = new ArrayList<String>();
            compareMetric("passRate", prior.path("passRate"), current.passRate, deltas, regressions, !live);
            compareMetric("meanReciprocalRank", prior.path("meanReciprocalRank"), current.meanReciprocalRank, deltas, regressions, !live);
            current.metrics.forEach((name, metric) -> {
                JsonNode previous = prior.path("metrics").path(name);
                compareMetric(name, previous.path("rate"), metric.rate, deltas, regressions, !live);
                if (!live && previous.path("graded").asInt(metric.graded) != metric.graded) {
                    regressions.add("Graded sample count changed: " + name);
                }
            });
            if (!live) {
                prior.path("metrics").propertyNames().stream().filter(name -> !current.metrics.containsKey(name))
                        .forEach(name -> regressions.add("Missing metric: " + name));
                if (current.skipped > 0) {
                    regressions.add("The offline run did not grade all scenarios.");
                }
            }
            compareMetric("averageLatencyMs", prior.path("averageLatencyMs"), current.averageLatencyMs, deltas, regressions, false);
            compareMetric("p95LatencyMs", prior.path("p95LatencyMs"), current.p95LatencyMs, deltas, regressions, false);
            return new Comparison("Compared to a previous run with matching configuration.", deltas, regressions);
        }
    }

    private static void compareMetric(String name, JsonNode previous, Double current, Map<String, Double> deltas,
                                      List<String> regressions, boolean gate) {
        if (current == null || !previous.isNumber()) {
            if (gate && previous.isNumber()) {
                regressions.add("Missing baseline metric: " + name);
            }
            return;
        }
        double difference = current - previous.asDouble();
        deltas.put(name, difference);
        if (gate && difference < -1e-9) {
            regressions.add(name + " fell below its measured baseline");
        }
    }

    private static String markdown(Report report) {
        var output = new StringBuilder("# AgentOps evaluation — ").append(report.configuration.mode).append("\n\n");
        output.append(report.configuration.mode.equals("offline")
                ? "Deterministic regression run. Scripted chat responses are not a measurement of model quality.\n"
                : "Live provider run on fictional fixtures. Scores apply to this selection and observed routes only.\n");
        output.append("\n- Dataset: `").append(report.configuration.datasetVersion).append("` (`")
                .append(report.configuration.datasetSha256).append("`)\n- Chat: `").append(report.configuration.chatModel)
                .append("`; embeddings: `").append(report.configuration.embeddingModel).append("`, ")
                .append(report.configuration.dimensions).append(" dimensions\n- Cosine threshold: ")
                .append(report.configuration.similarityThreshold).append("; K: ").append(report.configuration.topK)
                .append("; max output per chat request: ").append(report.configuration.maxOutputTokens).append(" tokens\n");
        if (!report.routedModels.isEmpty()) {
            output.append("- Observed chat routes: ").append(String.join(", ", report.routedModels)).append('\n');
        }
        if (report.configuration.maxRequests != null) {
            output.append("- Live budget: ").append(report.configuration.maxRequests).append(" requests; ")
                    .append(report.configuration.maxTokens).append(" reserved/observed tokens\n");
        }
        if (report.setupFailure != null) {
            output.append("- Setup failure: ").append(report.setupFailure).append('\n');
        }
        output.append("\n## Results\n\n| Scope | Passed | Failed | Skipped | Hit Rate@K | MRR | Avg ms | P95 ms |\n")
                .append("| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |\n");
        summaryRow(output, "Overall", report.overall);
        report.categories.forEach((category, summary) -> summaryRow(output, category, summary));
        output.append("\n## Checks\n\n| Metric | Passed / graded | Rate |\n| --- | ---: | ---: |\n");
        report.overall.metrics.forEach((name, result) -> output.append("| ").append(name).append(" | ")
                .append(result.passed).append(" / ").append(result.graded).append(" | ").append(number(result.rate)).append(" |\n"));
        output.append("\n## Usage\n\n| Scope | Chat requests | Embedding requests | Token reservations | Reported chat tokens (responses) | Reported embedding tokens (responses) | Budget denials |\n")
                .append("| --- | ---: | ---: | ---: | ---: | ---: | ---: |\n");
        usageRow(output, "Fixture setup", report.setupUsage);
        usageRow(output, "Scenarios", report.usage.after(report.setupUsage));
        output.append("\n## Baseline\n\n").append(report.baseline.message).append('\n');
        report.baseline.deltas.forEach((name, delta) -> output.append("- ").append(name).append(": ")
                .append(String.format(Locale.ROOT, "%+.3f", delta)).append('\n'));
        report.baseline.regressions.forEach(message -> output.append("- Regression: ").append(message).append('\n'));
        output.append("\n## Failed or skipped scenarios\n\n");
        var problems = report.results.stream().filter(result -> result.outcome() != Outcome.PASSED).toList();
        if (problems.isEmpty()) {
            output.append("None.\n");
        }
        for (var result : problems) {
            output.append("- `").append(result.id()).append("` (").append(result.category()).append(", ")
                    .append(result.outcome()).append("): ").append(String.join(" ", result.explanations())).append('\n');
        }
        return output.toString();
    }

    private static void summaryRow(StringBuilder output, String label, Summary summary) {
        var retrieval = summary.metrics.get("retrievalHit");
        output.append("| ").append(label).append(" | ").append(summary.passed).append(" | ").append(summary.failed)
                .append(" | ").append(summary.skipped).append(" | ").append(number(retrieval == null ? null : retrieval.rate))
                .append(" | ").append(number(summary.meanReciprocalRank)).append(" | ").append(number(summary.averageLatencyMs))
                .append(" | ").append(number(summary.p95LatencyMs)).append(" |\n");
    }

    private static void usageRow(StringBuilder out, String label, EvaluationBudget.Usage usage) {
        out.append("| ").append(label).append(" | ").append(usage.chatRequests()).append(" | ").append(usage.embeddingRequests())
                .append(" | ").append(usage.reservedTokens()).append(" | ").append(usage.chatUsageReports() == 0 ? "—"
                        : usage.reportedChatTokens() + " (" + usage.chatUsageReports() + ")")
                .append(" | ").append(usage.embeddingUsageReports() == 0 ? "—"
                        : usage.reportedEmbeddingTokens() + " (" + usage.embeddingUsageReports() + ")")
                .append(" | ").append(usage.budgetDenials()).append(" |\n");
    }

    private static String number(Double value) {
        return value == null ? "—" : String.format(Locale.ROOT, "%.3f", value);
    }

    record Configuration(String mode, String datasetVersion, String datasetSha256, String chatModel, String embeddingModel,
                         int dimensions, int topK, double similarityThreshold, int maxOutputTokens, Integer maxRequests,
                         Long maxTokens, List<String> scenarioIds) {}
    record Metric(int passed, int graded, double rate) {}
    record Summary(long scenarios, long passed, long failed, long skipped, Double passRate, Map<String, Metric> metrics,
                   int retrievalCases, Double meanReciprocalRank, Double averageLatencyMs, Double p95LatencyMs) {}
    record Comparison(String message, Map<String, Double> deltas, List<String> regressions) {}
    record Report(Configuration configuration, Set<String> routedModels, Summary overall, Map<String, Summary> categories,
                  EvaluationBudget.Usage setupUsage, EvaluationBudget.Usage usage, String setupFailure, Comparison baseline,
                  long criticalFailures, List<Result> results) {}
    record Gate(long criticalFailures, List<String> regressions) {}
}
