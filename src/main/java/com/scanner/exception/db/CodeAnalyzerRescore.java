package com.scanner.exception.db;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.scanner.complexity.CodeAnalyzerCatalogBundle;
import com.scanner.complexity.HealthScoreEngine;
import com.scanner.complexity.HealthScoreMeasurement;
import com.scanner.complexity.RiskCalculator;
import com.scanner.complexity.RiskLevel;
import com.scanner.exception.config.Config;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

/** PMD olmadan {@code env.code_analyzer_method_result} skorlarını günceller. */
public final class CodeAnalyzerRescore {

    public record Result(int updated, int skippedIncomplete, int skippedImputed, List<String> warnings) { }

    private CodeAnalyzerRescore() {
    }

    public static Result run(Connection con, Config.Db db, long scanRunId) throws SQLException {
        CodeAnalyzerCatalogBundle bundle = CodeAnalyzerConfigLoader.load(con, db);
        return run(con, db, scanRunId, bundle);
    }

    public static Result run(Connection con, Config.Db db, long scanRunId, CodeAnalyzerCatalogBundle bundle)
            throws SQLException {
        String table = db.methodRiskTable;
        List<String> warnings = new ArrayList<>();
        int updated = 0;
        int skippedIncomplete = 0;
        int skippedImputed = 0;
        boolean qualityColumn = columnExists(con, table, "quality_score");
        boolean qualityInputsColumn = columnExists(con, table, "quality_inputs_json");
        boolean configIdColumn = columnExists(con, table, "config_id");
        boolean artifactColumn = columnExists(con, table, "artifact_id");

        String select = "SELECT id, risk_inputs_json::text, risk_level"
                + (artifactColumn ? ", artifact_id" : "")
                + " FROM " + table + " WHERE scan_run_id = ?";
        String update = "UPDATE " + table + " SET risk_score = ?, risk_level = ?"
                + (qualityColumn ? ", quality_score = ?" : "")
                + ", risk_inputs_json = ?::jsonb"
                + (qualityInputsColumn ? ", quality_inputs_json = ?::jsonb" : "")
                + (configIdColumn ? ", config_id = ?" : "")
                + " WHERE id = ?";

        try (PreparedStatement psSel = con.prepareStatement(select);
             PreparedStatement psUpd = con.prepareStatement(update)) {
            psSel.setLong(1, scanRunId);
            try (ResultSet rs = psSel.executeQuery()) {
                while (rs.next()) {
                    long rowId = rs.getLong(1);
                    String riskInputs = rs.getString(2);
                    String riskLevel = rs.getString(3);
                    Long artifactId = artifactColumn ? readLong(rs, 4) : null;

                    if ("ölçülemedi".equalsIgnoreCase(riskLevel)) {
                        skippedImputed++;
                        continue;
                    }
                    var payload = HealthScoreMeasurement.parseFromRiskInputs(riskInputs);
                    if (payload.isEmpty()) {
                        skippedIncomplete++;
                        continue;
                    }
                    HealthScoreMeasurement.Payload m = payload.get();
                    HealthScoreEngine engine = bundle.engineForArtifact(artifactId);
                    long configId = bundle.configIdForArtifact(artifactId);
                    HealthScoreEngine.MethodScore score = engine.scoreMethod(
                            m.signals(), m.hits(), m.excludedFromHealthScore(), m.omittedSignals());

                    String patchedRisk = patchRiskInputsScores(riskInputs, score);
                    int i = 1;
                    psUpd.setBigDecimal(i++, bd(score.complexity()));
                    psUpd.setString(i++, score.complexityLevel() == null
                            ? RiskLevel.LOW.name() : score.complexityLevel().name());
                    if (qualityColumn) {
                        psUpd.setBigDecimal(i++, bd(score.quality()));
                    }
                    psUpd.setString(i++, patchedRisk);
                    if (qualityInputsColumn) {
                        psUpd.setString(i++, score.qualityInputsJson());
                    }
                    if (configIdColumn) {
                        if (configId > 0) {
                            psUpd.setLong(i++, configId);
                        } else {
                            psUpd.setNull(i++, Types.BIGINT);
                        }
                    }
                    psUpd.setLong(i, rowId);
                    psUpd.addBatch();
                    updated++;
                }
            }
            psUpd.executeBatch();
            con.commit();
        } catch (SQLException e) {
            con.rollback();
            throw e;
        }
        if (updated > 0) {
            warnings.add("Rescore scan_run_id=" + scanRunId + ": güncellenen=" + updated
                    + ", eksik ölçüm=" + skippedIncomplete + ", ölçülemedi=" + skippedImputed);
        }
        return new Result(updated, skippedIncomplete, skippedImputed, warnings);
    }

    private static String patchRiskInputsScores(String riskInputs, HealthScoreEngine.MethodScore score) {
        JsonObject root = JsonParser.parseString(riskInputs).getAsJsonObject();
        root.addProperty("complexityScore", RiskCalculator.roundScore(score.complexity()));
        root.addProperty("qualityScore", RiskCalculator.roundScore(score.quality()));
        if (root.has(HealthScoreMeasurement.RISK_INPUTS_KEY)) {
            JsonObject m = root.getAsJsonObject(HealthScoreMeasurement.RISK_INPUTS_KEY);
            if (m.has("catalogVersionId")) {
                // config_id UPDATE ile hizalanır; measurement içi isteğe güncellenir
            }
        }
        return root.toString();
    }

    private static BigDecimal bd(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }

    private static Long readLong(ResultSet rs, int col) throws SQLException {
        long v = rs.getLong(col);
        return rs.wasNull() ? null : v;
    }

    private static boolean columnExists(Connection con, String table, String column) throws SQLException {
        String sql = "SELECT EXISTS (SELECT 1 FROM pg_attribute"
                + " WHERE attrelid = to_regclass(?) AND attname = ? AND attnum > 0 AND NOT attisdropped)";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, table);
            ps.setString(2, column);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }
}