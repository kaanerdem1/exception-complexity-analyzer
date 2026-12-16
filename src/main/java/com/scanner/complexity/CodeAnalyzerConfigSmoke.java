package com.scanner.complexity;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * DB olmadan config_json → motor → skor zincirini doğrular.
 * Derleme sonrası: {@code mvn -q exec:java -Dexec.mainClass=com.scanner.complexity.CodeAnalyzerConfigSmoke}
 */
public final class CodeAnalyzerConfigSmoke {

    private CodeAnalyzerConfigSmoke() {
    }

    public static void main(String[] args) throws Exception {
        Path golden = Path.of("docs/fixtures/code-analyzer-config-golden.json");
        if (!Files.isRegularFile(golden)) {
            golden = Path.of(System.getProperty("user.dir")).resolve(golden);
        }
        String baseJson = Files.readString(golden);
        HealthScoreCatalog catalog = HealthScoreCatalog.parseJson(baseJson);
        HealthScoreEngine engine = new HealthScoreEngine(catalog);

        HealthScoreEngine.Signals signals = new HealthScoreEngine.Signals(22, 8, 120, 45, 2, 3, 1);
        List<HealthScoreEngine.Hit> hits = List.of(new HealthScoreEngine.Hit("EmptyCatchBlock", false));
        HealthScoreEngine.MethodScore a = engine.scoreMethod(signals, hits, false, java.util.Set.of());

        JsonObject tuned = JsonParser.parseString(baseJson).getAsJsonObject();
        tuned.getAsJsonArray("rules").get(0).getAsJsonObject().addProperty("metric_max", 10);
        HealthScoreEngine engineTight = new HealthScoreEngine(HealthScoreCatalog.parseJson(tuned.toString()));
        HealthScoreEngine.MethodScore b = engineTight.scoreMethod(signals, hits, false, java.util.Set.of());

        if (Math.abs(a.complexity() - b.complexity()) < 0.01) {
            throw new IllegalStateException("metric_max değişince skor değişmedi: " + a.complexity() + " vs " + b.complexity());
        }

        HealthScoreCatalog jarCatalog = HealthScoreCatalog.parseJson(tuned.toString());
        CodeAnalyzerCatalogBundle bundle = new CodeAnalyzerCatalogBundle(
                1L, catalog, Map.of(99L, new CodeAnalyzerCatalogBundle.JarEntry(
                        2L, jarCatalog, new HealthScoreEngine(jarCatalog))));
        double globalC = bundle.globalEngine().scoreMethod(signals, hits, false).complexity();
        double jarC = bundle.engineForArtifact(99L).scoreMethod(signals, hits, false).complexity();
        if (Math.abs(globalC - jarC) < 0.01) {
            throw new IllegalStateException("Jar override motoru global ile aynı skor üretti");
        }

        String measurement = HealthScoreMeasurement.toJson(signals, hits, java.util.Set.of(), false, 1L, "db");
        if (!HealthScoreMeasurement.isComplete(wrapRiskInputs(measurement))) {
            throw new IllegalStateException("Measurement round-trip başarısız");
        }

        System.out.println("OK config_json parse, weight, jar bundle (artifact_id=99), measurement");
        System.out.printf("  global complexity=%.2f, jar complexity=%.2f%n", globalC, jarC);
        System.out.printf("  metric_max 40→10: %.2f → %.2f%n", a.complexity(), b.complexity());
    }

    private static String wrapRiskInputs(String measurementJson) {
        return "{\"schema\":28,\"rescoreMeasurement\":" + measurementJson + "}";
    }
}