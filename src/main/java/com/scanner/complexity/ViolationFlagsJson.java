package com.scanner.complexity;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.List;

/** PMD ihlalleri satır numarasıyla — {@code risk_inputs_json.violationFlags}, {@code quality_inputs_json.flags}. */
public final class ViolationFlagsJson {

    public static final String RISK_INPUTS_KEY = "violationFlags";

    private ViolationFlagsJson() {
    }

    public static String build(HealthScoreCatalog catalog, List<HealthScoreEngine.Hit> hits) {
        JsonObject root = new JsonObject();
        root.add("complexity", flagsForAxis(catalog, hits, HealthScoreCatalog.Axis.COMPLEXITY));
        root.add("quality", flagsForAxis(catalog, hits, HealthScoreCatalog.Axis.QUALITY));
        return root.toString();
    }

    private static JsonArray flagsForAxis(HealthScoreCatalog catalog, List<HealthScoreEngine.Hit> hits,
                                         HealthScoreCatalog.Axis axis) {
        JsonArray arr = new JsonArray();
        if (hits == null || catalog == null) {
            return arr;
        }
        for (HealthScoreEngine.Hit hit : hits) {
            if (hit.ruleName() == null || hit.ruleName().isBlank()) {
                continue;
            }
            HealthScoreCatalog.Rule rule = catalog.find(hit.ruleName());
            if (rule == null || rule.kind() != HealthScoreCatalog.Kind.VIOLATION || rule.axis() != axis) {
                continue;
            }
            arr.add(flagObject(hit, rule.id()));
        }
        return arr;
    }

    private static JsonObject flagObject(HealthScoreEngine.Hit hit, String ruleId) {
        JsonObject o = new JsonObject();
        o.addProperty("ruleId", ruleId);
        o.addProperty("ruleName", hit.ruleName());
        if (hit.beginLine() > 0) {
            o.addProperty("beginLine", hit.beginLine());
        }
        if (hit.endLine() > 0) {
            o.addProperty("endLine", hit.endLine());
        }
        o.addProperty("lowWeight", hit.lowWeight());
        return o;
    }

    /** Kalite JSON'una {@code flags} dizisi ekler (varsa üzerine yazar). */
    public static String mergeQualityFlags(String qualityInputsJson, String violationFlagsJson) {
        if (violationFlagsJson == null || violationFlagsJson.isBlank()) {
            return qualityInputsJson;
        }
        JsonObject flagsRoot = JsonParser.parseString(violationFlagsJson).getAsJsonObject();
        if (!flagsRoot.has("quality")) {
            return qualityInputsJson;
        }
        JsonArray qualityFlags = flagsRoot.getAsJsonArray("quality");
        if (qualityFlags.isEmpty()) {
            return qualityInputsJson;
        }
        JsonObject quality = qualityInputsJson == null || qualityInputsJson.isBlank()
                ? new JsonObject()
                : JsonParser.parseString(qualityInputsJson).getAsJsonObject();
        quality.add("flags", qualityFlags.deepCopy());
        return quality.toString();
    }
}