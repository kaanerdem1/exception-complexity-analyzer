package com.scanner.complexity;

import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.io.Writer;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Gson {@code toJson} yerine doğrudan {@link Writer}'a yazar; dev JSON için ek String kopyası oluşturmaz. */
public final class AnalysisReportJsonWriter {

    private AnalysisReportJsonWriter() {
    }

    public static void write(AnalysisReport report, Writer out, boolean compact) throws IOException {
        write(report, out, compact, MethodAccessorFilter.DEFAULT_PUBLISH_MIN_SCORE);
    }

    public static void write(AnalysisReport report, Writer out, boolean compact, double methodRiskMinScore)
            throws IOException {
        JsonWriter writer = new JsonWriter(out);
        if (!compact) {
            writer.setIndent("  ");
        }
        writeReport(writer, report, methodRiskMinScore);
        writer.flush();
    }

    private static void writeReport(JsonWriter w, AnalysisReport report, double methodRiskMinScore) throws IOException {
        w.beginObject();
        w.name("tool").value(report.tool());
        w.name("generatedAt").value(report.generatedAt());
        w.name("analyzedPath").value(report.analyzedPath());
        w.name("parserLanguageLevel").value(report.parserLanguageLevel());
        writeRiskModel(w, report.riskModel());
        writeReading(w, methodRiskMinScore);
        writeSummary(w, report.summary());
        writeHealthDrill(w, report);
        writeScanDiagnostics(w, report.scanDiagnostics());
        if (report.pmdRulesetPhase() != null) {
            writePmdRulesetPhase(w, report.pmdRulesetPhase());
        }
        writeHotspots(w, report.topRiskyMethods());
        writeFiles(w, report.files(), methodRiskMinScore);
        writeErrors(w, report.errors());
        w.endObject();
    }

    private static void writeRiskModel(JsonWriter w, AnalysisReport.RiskModel model) throws IOException {
        w.name("riskModel");
        w.beginObject();
        w.name("version").value(model.version());
        w.name("formula").value(model.formula());
        w.name("weights");
        w.beginObject();
        for (Map.Entry<String, Double> e : model.weights().entrySet()) {
            w.name(e.getKey()).value(e.getValue());
        }
        w.endObject();
        w.name("thresholds");
        w.beginObject();
        for (Map.Entry<String, List<Integer>> e : model.thresholds().entrySet()) {
            w.name(e.getKey());
            w.beginArray();
            for (int v : e.getValue()) {
                w.value(v);
            }
            w.endArray();
        }
        w.endObject();
        w.endObject();
    }

    private static void writeHealthDrill(JsonWriter w, AnalysisReport report) throws IOException {
        w.name("healthDrillDown");
        w.beginArray();
        String root = report.analyzedPath();
        java.util.function.Function<String, String> moduleOf = root == null || root.isBlank()
                ? null
                : ModuleRootIndex.forScanRoot(Path.of(root))::moduleRoot;
        for (Map<String, Object> module : HealthScoreEngine.get().drill(report.files(), moduleOf)) {
            w.beginObject();
            w.name("module").value(String.valueOf(module.get("module")));
            w.name("worstClasses");
            w.beginArray();
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> classes = (List<Map<String, Object>>) module.get("worstClasses");
            if (classes != null) {
                for (Map<String, Object> type : classes) {
                    w.beginObject();
                    w.name("file").value(String.valueOf(type.get("file")));
                    w.name("name").value(String.valueOf(type.get("name")));
                    w.name("complexityScore").value(((Number) type.get("complexityScore")).doubleValue());
                    w.name("qualityScore").value(((Number) type.get("qualityScore")).doubleValue());
                    w.name("worstMethods");
                    w.beginArray();
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> methods = (List<Map<String, Object>>) type.get("worstMethods");
                    if (methods != null) {
                        for (Map<String, Object> method : methods) {
                            w.beginObject();
                            w.name("signature").value(String.valueOf(method.get("signature")));
                            w.name("startLine").value(((Number) method.get("startLine")).intValue());
                            w.name("complexityScore").value(((Number) method.get("complexityScore")).doubleValue());
                            w.name("qualityScore").value(((Number) method.get("qualityScore")).doubleValue());
                            w.endObject();
                        }
                    }
                    w.endArray();
                    w.endObject();
                }
            }
            w.endArray();
            w.endObject();
        }
        w.endArray();
    }

    private static void writeSummary(JsonWriter w, AnalysisReport.Summary s) throws IOException {
        w.name("summary");
        w.beginObject();
        w.name("filesScanned").value(s.filesScanned());
        w.name("filesParsed").value(s.filesParsed());
        w.name("filesFailed").value(s.filesFailed());
        w.name("classCount").value(s.classCount());
        w.name("methodCount").value(s.methodCount());
        w.name("totalCodeLines").value(s.totalCodeLines());
        w.name("projectComplexityScore").value(s.projectRiskScore());
        w.name("projectComplexityBand").value(HealthScoreEngine.complexityBand(s.projectRiskScore()));
        w.name("projectQualityScore").value(s.projectQualityScore());
        w.name("projectQualityBand").value(HealthScoreEngine.qualityBand(s.projectQualityScore()));
        w.name("moduleSummaries");
        w.beginArray();
        for (AnalysisReport.ModuleRiskSummary module : s.moduleSummaries()) {
            w.beginObject();
            w.name("moduleRoot").value(module.moduleRoot());
            w.name("methodCount").value(module.methodCount());
            w.name("codeLines").value(module.codeLines());
            w.name("complexityScore").value(module.locWeightedRiskScore());
            w.name("complexityBand").value(HealthScoreEngine.complexityBand(module.locWeightedRiskScore()));
            w.name("qualityScore").value(module.locWeightedQualityScore());
            w.name("qualityBand").value(HealthScoreEngine.qualityBand(module.locWeightedQualityScore()));
            w.endObject();
        }
        w.endArray();
        w.endObject();
    }

    private static void writeScanDiagnostics(JsonWriter w, ScanDiagnostics d) throws IOException {
        if (d == null) {
            return;
        }
        w.name("scanDiagnostics");
        w.beginObject();
        w.name("completionStatus").value(d.completionStatus());
        w.name("lastPhaseTr").value(d.lastPhaseTr());
        if (d.fatalPhaseTr() != null) {
            w.name("fatalPhaseTr").value(d.fatalPhaseTr());
        }
        if (d.fatalMessage() != null) {
            w.name("fatalMessage").value(d.fatalMessage());
        }
        if (d.lastFileAttempted() != null) {
            w.name("lastFileAttempted").value(d.lastFileAttempted());
        }
        w.name("parseFailureRatio").value(d.parseFailureRatio());
        w.name("errorsByCategory");
        w.beginObject();
        for (Map.Entry<String, Integer> e : d.errorsByCategory().entrySet()) {
            w.name(e.getKey()).value(e.getValue());
        }
        w.endObject();
        w.name("recommendationsTr");
        w.beginArray();
        for (String tip : d.recommendationsTr()) {
            w.value(tip);
        }
        w.endArray();
        w.endObject();
    }

    private static void writeHotspots(JsonWriter w, List<AnalysisReport.RiskHotspot> hotspots) throws IOException {
        w.name("topRiskyMethods");
        w.beginArray();
        for (AnalysisReport.RiskHotspot h : hotspots) {
            w.beginObject();
            w.name("file").value(h.file());
            w.name("packageName").value(h.packageName());
            w.name("className").value(h.className());
            w.name("method").value(h.method());
            w.name("startLine").value(h.startLine());
            w.name("complexityScore").value(h.riskScore());
            w.name("complexityBand").value(HealthScoreEngine.complexityBand(h.riskScore()));
            w.name("qualityScore").value(h.qualityScore());
            w.name("qualityBand").value(HealthScoreEngine.qualityBand(h.qualityScore()));
            w.name("cyclomaticComplexity").value(h.cyclomaticComplexity());
            w.name("cognitiveComplexity").value(h.cognitiveComplexity());
            w.name("codeLines").value(h.codeLines());
            w.name("maxNestingDepth").value(h.maxNestingDepth());
            w.name("parameterCount").value(h.parameterCount());
            writeStringList(w, "riskFactors", h.riskFactors());
            w.endObject();
        }
        w.endArray();
    }

    private static void writeFiles(JsonWriter w, List<AnalysisReport.FileMetric> files, double methodRiskMinScore)
            throws IOException {
        w.name("files");
        w.beginArray();
        for (AnalysisReport.FileMetric file : files) {
            w.beginObject();
            w.name("path").value(file.path());
            w.name("packageName").value(file.packageName());
            w.name("codeLines").value(file.codeLines());
            w.name("classCount").value(file.classCount());
            w.name("methodCount").value(file.methodCount());
            w.name("complexityScore").value(file.riskScore());
            w.name("complexityBand").value(HealthScoreEngine.complexityBand(file.riskScore()));
            w.name("qualityScore").value(file.qualityScore());
            w.name("qualityBand").value(HealthScoreEngine.qualityBand(file.qualityScore()));
            w.name("classes");
            w.beginArray();
            for (AnalysisReport.ClassMetric type : file.classes()) {
                w.beginObject();
                w.name("name").value(type.name());
                w.name("kind").value(type.kind());
                w.name("startLine").value(type.startLine());
                w.name("endLine").value(type.endLine());
                w.name("methodCount").value(type.methodCount());
                w.name("codeLines").value(type.codeLines());
                w.name("complexityScore").value(type.riskScore());
                w.name("complexityBand").value(HealthScoreEngine.complexityBand(type.riskScore()));
                w.name("qualityScore").value(type.qualityScore());
                w.name("qualityBand").value(HealthScoreEngine.qualityBand(type.qualityScore()));
                writeStringList(w, "riskFactors", type.riskFactors());
                w.name("methods");
                w.beginArray();
                for (MethodMetric m : type.methods()) {
                    if (MethodAccessorFilter.omitFromPublishedReport(m, methodRiskMinScore)) {
                        continue;
                    }
                    writeMethod(w, file.path(), type.name(), m);
                }
                w.endArray();
                w.endObject();
            }
            w.endArray();
            w.endObject();
        }
        w.endArray();
    }

    private static void writeMethod(JsonWriter w, String filePath, String className, MethodMetric m)
            throws IOException {
        w.beginObject();
        w.name("methodUid").value(methodUid(filePath, className, m.signature(), m.startLine()));
        w.name("name").value(m.name());
        w.name("kind").value(m.kind());
        w.name("signature").value(m.signature());
        w.name("startLine").value(m.startLine());
        w.name("endLine").value(m.endLine());
        w.name("codeLines").value(m.codeLines());
        w.name("nonCodeLines").value(Math.max(0, m.physicalLines() - m.codeLines()));
        w.name("cyclomaticComplexity").value(m.cyclomaticComplexity());
        w.name("cognitiveComplexity").value(m.cognitiveComplexity());
        w.name("npathComplexity").value(m.npathComplexity());
        w.name("npathCapped").value(m.npathComplexity() >= PmdMetricsAligner.NPATH_CAP);
        w.name("ncssCount").value(m.ncssCount());
        w.name("maxNestingDepth").value(m.maxNestingDepth());
        w.name("parameterCount").value(m.parameterCount());
        w.name("emptyCatchBlocks").value(m.emptyCatchBlocks());
        if (m.metricsImputed()) {
            w.name("complexityScore").nullValue();
            w.name("complexityBand").value("ölçülemedi");
            w.name("qualityScore").nullValue();
            w.name("qualityBand").value("ölçülemedi");
        } else {
            w.name("complexityScore").value(m.riskScore());
            w.name("complexityBand").value(HealthScoreEngine.complexityBand(m.riskScore()));
            w.name("qualityScore").value(m.qualityScore());
            w.name("qualityBand").value(HealthScoreEngine.qualityBand(m.qualityScore()));
        }
        if (m.excludedFromHealthScore()) {
            w.name("excludedFromHealthScore").value(true);
        }
        if (m.metricsImputed()) {
            w.name("metricsImputed").value(true);
        }
        writeStringList(w, "riskFactors", m.riskFactors());
        w.endObject();
    }

    /** İki skorun yönü. PDF bunları yan yana gösterirken yönün yazılmasını ister. */
    private static void writeReading(JsonWriter w, double methodRiskMinScore) throws IOException {
        w.name("reading");
        w.beginObject();
        w.name("complexity").value("0-100 puan, yüksek kötü. Kolon risk_score.");
        w.name("quality").value("0-100 puan, yüksek iyi. Kolon quality_score.");
        w.name("counts").value("codeLines, nonCodeLines, cyclomaticComplexity, cognitiveComplexity, "
                + "npathComplexity, ncssCount, maxNestingDepth, parameterCount, emptyCatchBlocks count'tur. "
                + "Puan değildir. Tablo kolonları bu sayıların aynısını okur. "
                + "emptyCatchBlocks yolu riskBreakdown.extraSubScores.emptyCatchBlocks'tur; adında puan geçse de adettir.");
        w.name("bands").value("kalite: 90 çok iyi, 75 iyi, 50 orta, 25 zayıf, altı kritik. karmaşıklık bantları ters.");
        w.name("rollup").value("sınıf = satır ağırlıklı metot ortalaması ile sınıf kuralları, yarı yarıya. "
                + "modül ve proje = sınıf skorunun satır ağırlıklı ortalaması.");
        w.name("omittedMethods").value("trivial get/set/is ve karmaşıklığı " + methodRiskMinScore
                + " altındaki metotlar files içine yazılmaz. summary.methodCount onları da sayar.");
        HealthScoreCatalog.Rule cycloRule = HealthScoreEngine.get().catalog().find("CyclomaticComplexity");
        int cycloMax = cycloRule == null || cycloRule.metricMax() < 1 ? 40 : cycloRule.metricMax();
        String cycloTail = cycloRule != null && cycloRule.overflowMax() > cycloMax
                ? " Pay " + cycloMax + " değerinde dolar; " + cycloRule.overflowMax()
                + " değerine kadar logaritmik artar."
                : " Skor tavanı " + cycloMax + ".";
        w.name("cyclomaticComplexity").value("1 metoda giriştir. Her if, for, while, do, foreach, catch, throw, "
                + "switch case, &&, || ve üçlü ifade +1. 14 demek 13 karar noktası demektir. İç içe derinlik değildir."
                + cycloTail);
        w.name("npathComplexity").value("Yürütme yolu sayısıdır, satır sayısı değildir. 1'den başlar. "
                + "Art arda if, döngü, && ve || yolları çarpar; if-else ile switch kolları toplar. "
                + "12 art arda if 4096 yoldur ve öyle yazılır. Sayım 10000'de durur. Puan logaritmiktir: "
                + "1 yol 0, 20 yol payın yüzde 33'ü, 298 yol yüzde 62'si, 10000 yol tamamı.");
        w.name("npathCapped").value("true ise yazılan yol sayısı tavan 10000. Sayım 10000'de durdu "
                + "ya da dallanma 30 ve üstü olduğu için sayılmadı. 10000 gerçek yol sayısı değildir. "
                + "NPath payının tamamı riske eklenir.");
        w.endObject();
    }

    private static void writePmdRulesetPhase(JsonWriter w, AnalysisReport.PmdRulesetPhase phase)
            throws IOException {
        w.name("pmdRulesetPhase");
        w.beginObject();
        w.name("rulesetPath").value(phase.rulesetPath());
        w.name("violationCount").value(phase.violationCount());
        w.endObject();
    }

    /** {@link ComplexityJson} veritabanı sütunu. Rapor dosyasına yazılmaz. */
    static void writeRiskInputs(JsonWriter w, MethodMetric m, String profileVersion, String pipeline)
            throws IOException {
        w.name("riskInputs");
        w.beginObject();
        w.name("schema").value(IncrementalStateSupport.CACHE_SCHEMA_VERSION);
        w.name("profile").value(profileVersion == null ? "" : profileVersion);
        w.name("pipeline").value(pipeline);
        if (m.metricsImputed()) {
            w.name("complexityScore").nullValue();
            w.name("qualityScore").nullValue();
            w.name("status").value("ölçülemedi");
        } else {
            w.name("complexityScore").value(RiskCalculator.roundScore(m.riskScore()));
            w.name("qualityScore").value(RiskCalculator.roundScore(m.qualityScore()));
        }
        w.name("npathCapped").value(!m.metricsImputed() && m.npathComplexity() >= PmdMetricsAligner.NPATH_CAP);
        w.name("units");
        w.beginObject();
        w.name("complexityScore").value("puan");
        w.name("qualityScore").value("puan");
        w.name("metrics").value("count");
        w.name("emptyCatchBlocks").value("count");
        w.endObject();
        w.name("metrics");
        w.beginObject();
        w.name("codeLines").value(m.codeLines());
        w.name("nonCodeLines").value(Math.max(0, m.physicalLines() - m.codeLines()));
        writeMeasuredCount(w, "cyclomaticComplexity", m.cyclomaticComplexity(), m.metricsImputed());
        writeMeasuredCount(w, "cognitiveComplexity", m.cognitiveComplexity(), m.metricsImputed());
        writeMeasuredCount(w, "npathComplexity", m.npathComplexity(), m.metricsImputed());
        writeMeasuredCount(w, "ncssCount", m.ncssCount(), m.metricsImputed());
        writeMeasuredCount(w, "maxNestingDepth", m.maxNestingDepth(), m.metricsImputed());
        w.name("parameterCount").value(m.parameterCount());
        w.endObject();
        // Üretilen kolon empty_catch_blocks bu yolu okur.
        w.name("riskBreakdown");
        w.beginObject();
        w.name("extraSubScores");
        w.beginObject();
        if (m.metricsImputed()) {
            w.name("emptyCatchBlocks").nullValue();
        } else {
            w.name("emptyCatchBlocks").value(m.emptyCatchBlocks());
        }
        w.endObject();
        w.endObject();
        writeStringList(w, "riskFactors", m.riskFactors());
        writeComplexityLines(w, m.riskFactors());
        if (m.rescoreMeasurementJson() != null && !m.rescoreMeasurementJson().isBlank()) {
            w.name(HealthScoreMeasurement.RISK_INPUTS_KEY);
            w.jsonValue(m.rescoreMeasurementJson());
        }
        if (m.violationFlagsJson() != null && !m.violationFlagsJson().isBlank()) {
            w.name(ViolationFlagsJson.RISK_INPUTS_KEY);
            w.jsonValue(m.violationFlagsJson());
        }
        w.endObject();
    }

    private static final Pattern RISK_LINE = Pattern.compile(
            "^(\\S+)\\s+(\\S+)\\s+(?:sayım|adet)=(\\d+)(?:\\s+tavan=(\\d+))?.*?\\brisk\\+([\\d.]+)\\s*$");
    private static final Pattern RISK_CAP = Pattern.compile(
            "^risk kalemleri ham ([\\d.]+), tavan (\\d+) uygulandı$");

    /** Yalnız karmaşıklık puanı. Kalite düşüşü ve açıklama cümlesi bu diziye girmez.
     *  rows ekrana hazırdır. total, satırların toplamıdır; ekran bunu yeniden toplamaz. */
    private static void writeComplexityLines(JsonWriter w, List<String> factors) throws IOException {
        java.util.List<ComplexityLine> lines = new java.util.ArrayList<>();
        String cappedTotal = null;
        if (factors != null) {
            for (String factor : factors) {
                String trimmed = factor.trim();
                Matcher cap = RISK_CAP.matcher(trimmed);
                if (cap.matches()) {
                    double raw = Double.parseDouble(cap.group(1));
                    int limit = Integer.parseInt(cap.group(2));
                    if (raw > limit) {
                        cappedTotal = "Ham toplam " + ScoreSheet.comma(raw) + ". Tavan " + limit
                                + " olduğu için karmaşıklık skoru " + limit + ".";
                    }
                    continue;
                }
                Matcher matcher = RISK_LINE.matcher(trimmed);
                if (!matcher.matches()) {
                    continue;
                }
                Integer max = matcher.group(4) == null ? null : Integer.parseInt(matcher.group(4));
                lines.add(new ComplexityLine(matcher.group(1), matcher.group(2),
                        Integer.parseInt(matcher.group(3)), max, Double.parseDouble(matcher.group(5))));
            }
        }
        w.name("lines");
        w.beginArray();
        double sum = 0;
        for (ComplexityLine line : lines) {
            w.beginObject();
            w.name("name").value(line.name);
            w.name("id").value(line.id);
            w.name("count").value(line.count);
            if (line.max != null) {
                w.name("max").value(line.max);
            }
            w.name("points").value(line.points);
            w.endObject();
            sum += line.points;
        }
        w.endArray();
        double lineSum = RiskCalculator.roundScore(sum);
        w.name("lineSum").value(lineSum);
        w.name("rows");
        w.beginArray();
        for (ComplexityLine line : lines) {
            String plain = ScoreSheet.comma(line.points);
            String measure = ScoreSheet.measure(line.name, line.count, line.max);
            w.beginObject();
            w.name("label").value(ScoreSheet.label(line.name));
            w.name("measure").value(measure);
            w.name("points").value(ScoreSheet.plus(line.points));
            w.name("detail").value(ScoreSheet.complexityDetail(line.name, measure, plain));
            w.endObject();
        }
        w.endArray();
        w.name("total").value(cappedTotal != null ? cappedTotal : ScoreSheet.comma(lineSum));
    }

    private record ComplexityLine(String name, String id, int count, Integer max, double points) {
    }

    static String methodUid(String filePath, String className, String signature, int startLine) {
        return filePath + "#" + className + "#" + signature + "#" + startLine;
    }

    private static void writeErrors(JsonWriter w, List<AnalysisReport.FileError> errors) throws IOException {
        w.name("errors");
        w.beginArray();
        for (AnalysisReport.FileError e : errors) {
            w.beginObject();
            w.name("file").value(e.file());
            w.name("message").value(e.message());
            w.name("category").value(e.category().name());
            w.name("className").value(e.className() == null ? "" : e.className());
            w.name("methodSignature").value(e.methodSignature() == null ? "" : e.methodSignature());
            w.name("startLine").value(e.startLine());
            w.name("endLine").value(e.endLine());
            w.endObject();
        }
        w.endArray();
    }

    private static void writeMeasuredCount(JsonWriter w, String name, int value, boolean imputed) throws IOException {
        w.name(name);
        if (imputed) {
            w.nullValue();
        } else {
            w.value(value);
        }
    }

    private static void writeStringList(JsonWriter w, String name, List<String> values) throws IOException {
        w.name(name);
        w.beginArray();
        for (String v : values) {
            w.value(v);
        }
        w.endArray();
    }

}
