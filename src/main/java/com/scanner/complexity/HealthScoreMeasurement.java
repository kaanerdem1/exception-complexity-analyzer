package com.scanner.complexity;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** PMD'siz rescore girdisi; {@code risk_inputs_json.rescoreMeasurement} içinde saklanır. */
public final class HealthScoreMeasurement {

    public static final int SCHEMA = 2;
    public static final String RISK_INPUTS_KEY = "rescoreMeasurement";

    private HealthScoreMeasurement() {
    }

    public record Payload(
            HealthScoreEngine.Signals signals,
            List<HealthScoreEngine.Hit> hits,
            Set<String> omittedSignals,
            boolean excludedFromHealthScore,
            long catalogVersionId,
            String catalogSource) {
    }

    public static String toJson(HealthScoreEngine.Signals signals,
                                List<HealthScoreEngine.Hit> hits,
                                Set<String> omittedSignals,
                                boolean excluded,
                                long configId,
                                String catalogSource) {
        JsonObject o = new JsonObject();
        o.addProperty("measurementSchema", SCHEMA);
        o.addProperty("excludedFromHealthScore", excluded);
        JsonArray omitted = new JsonArray();
        if (omittedSignals != null) {
            for (String s : omittedSignals) {
                omitted.add(s);
            }
        }
        o.add("omittedSignals", omitted);
        JsonObject sig = new JsonObject();
        sig.addProperty("cyclomatic", signals.cyclomatic());
        sig.addProperty("cognitive", signals.cognitive());
        sig.addProperty("npath", signals.npath());
        sig.addProperty("ncss", signals.ncss());
        sig.addProperty("parameters", signals.parameters());
        sig.addProperty("nesting", signals.nesting());
        sig.addProperty("elseIfChain", signals.elseIfChain());
        o.add("signals", sig);
        JsonArray hitArr = new JsonArray();
        if (hits != null) {
            for (HealthScoreEngine.Hit hit : hits) {
                JsonObject h = new JsonObject();
                h.addProperty("ruleName", hit.ruleName());
                h.addProperty("lowWeight", hit.lowWeight());
                if (hit.beginLine() > 0) {
                    h.addProperty("beginLine", hit.beginLine());
                }
                if (hit.endLine() > 0) {
                    h.addProperty("endLine", hit.endLine());
                }
                hitArr.add(h);
            }
        }
        o.add("hits", hitArr);
        o.addProperty("catalogVersionId", configId);
        o.addProperty("catalogSource", catalogSource == null ? "" : catalogSource);
        return o.toString();
    }

    /** {@code risk_inputs_json} metninden okur; eksik veya eski şema → empty. */
    public static java.util.Optional<Payload> parseFromRiskInputs(String riskInputsJson) {
        if (riskInputsJson == null || riskInputsJson.isBlank()) {
            return java.util.Optional.empty();
        }
        JsonElement root = JsonParser.parseString(riskInputsJson);
        if (!root.isJsonObject()) {
            return java.util.Optional.empty();
        }
        JsonObject obj = root.getAsJsonObject();
        if (!obj.has(RISK_INPUTS_KEY)) {
            return java.util.Optional.empty();
        }
        JsonObject m = obj.getAsJsonObject(RISK_INPUTS_KEY);
        if (!m.has("measurementSchema")) {
            return java.util.Optional.empty();
        }
        int schema = m.get("measurementSchema").getAsInt();
        if (schema != 1 && schema != SCHEMA) {
            return java.util.Optional.empty();
        }
        if (!m.has("signals") || !m.get("signals").isJsonObject()) {
            return java.util.Optional.empty();
        }
        if (!m.has("hits") || !m.get("hits").isJsonArray()) {
            return java.util.Optional.empty();
        }
        JsonObject sig = m.getAsJsonObject("signals");
        HealthScoreEngine.Signals signals = new HealthScoreEngine.Signals(
                intProp(sig, "cyclomatic"),
                intProp(sig, "cognitive"),
                intProp(sig, "npath"),
                intProp(sig, "ncss"),
                intProp(sig, "parameters"),
                intProp(sig, "nesting"),
                intProp(sig, "elseIfChain"));
        List<HealthScoreEngine.Hit> hits = new ArrayList<>();
        for (JsonElement el : m.getAsJsonArray("hits")) {
            if (!el.isJsonObject()) {
                continue;
            }
            JsonObject h = el.getAsJsonObject();
            if (!h.has("ruleName")) {
                continue;
            }
            int begin = h.has("beginLine") ? h.get("beginLine").getAsInt() : 0;
            int end = h.has("endLine") ? h.get("endLine").getAsInt() : 0;
            hits.add(new HealthScoreEngine.Hit(
                    h.get("ruleName").getAsString(),
                    h.has("lowWeight") && h.get("lowWeight").getAsBoolean(),
                    begin, end));
        }
        Set<String> omitted = new LinkedHashSet<>();
        if (m.has("omittedSignals") && m.get("omittedSignals").isJsonArray()) {
            for (JsonElement el : m.getAsJsonArray("omittedSignals")) {
                omitted.add(el.getAsString());
            }
        }
        boolean excluded = m.has("excludedFromHealthScore") && m.get("excludedFromHealthScore").getAsBoolean();
        long catalogId = m.has("catalogVersionId") ? m.get("catalogVersionId").getAsLong() : 0L;
        String source = m.has("catalogSource") ? m.get("catalogSource").getAsString() : "";
        return java.util.Optional.of(new Payload(signals, hits, omitted, excluded, catalogId, source));
    }

    public static boolean isComplete(String riskInputsJson) {
        return parseFromRiskInputs(riskInputsJson).isPresent();
    }

    private static int intProp(JsonObject o, String key) {
        return o.has(key) ? o.get(key).getAsInt() : 0;
    }

}