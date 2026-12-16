package com.scanner.exception.db;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.scanner.complexity.CodeAnalyzerCatalogBundle;
import com.scanner.complexity.HealthScoreCatalog;
import com.scanner.exception.config.Config;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

/** {@code env.code_analyzer_config} aktif satırlarını yükler. */
public final class CodeAnalyzerConfigLoader {

    private CodeAnalyzerConfigLoader() {
    }

    public static CodeAnalyzerCatalogBundle load(Connection con, Config.Db db) throws SQLException {
        String table = db.codeAnalyzerConfigTable;
        if (!tableExists(con, table)) {
            System.err.println("[CONFIG] " + table + " yok; classpath health-score-catalog.yaml kullanılıyor");
            return CodeAnalyzerCatalogBundle.classpathFallback();
        }
        long globalId = 0L;
        HealthScoreCatalog global = null;
        String globalSql = "SELECT id, config_json::text FROM " + table
                + " WHERE is_active = true AND artifact_id IS NULL ORDER BY id DESC LIMIT 1";
        try (PreparedStatement ps = con.prepareStatement(globalSql);
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                globalId = rs.getLong(1);
                global = parseConfigJson(rs.getString(2));
            }
        }
        if (global == null) {
            System.err.println("[CONFIG] Aktif global config yok; classpath health-score-catalog.yaml kullanılıyor");
            return CodeAnalyzerCatalogBundle.classpathFallback();
        }
        Map<Long, CodeAnalyzerCatalogBundle.JarEntry> jars = new HashMap<>();
        String jarSql = "SELECT id, artifact_id, config_json::text FROM " + table
                + " WHERE is_active = true AND artifact_id IS NOT NULL";
        try (PreparedStatement ps = con.prepareStatement(jarSql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                long id = rs.getLong(1);
                long artifactId = rs.getLong(2);
                HealthScoreCatalog catalog = parseConfigJson(rs.getString(3));
                jars.put(artifactId, new CodeAnalyzerCatalogBundle.JarEntry(
                        id, catalog, new com.scanner.complexity.HealthScoreEngine(catalog)));
            }
        }
        System.err.println("[CONFIG] Global config_id=" + globalId + ", jar override sayısı=" + jars.size());
        return new CodeAnalyzerCatalogBundle(globalId, global, jars);
    }

    private static HealthScoreCatalog parseConfigJson(String json) {
        JsonElement root = JsonParser.parseString(json);
        if (!root.isJsonObject()) {
            throw new IllegalArgumentException("config_json nesne değil");
        }
        return HealthScoreCatalog.parseJson(root.toString());
    }

    private static boolean tableExists(Connection con, String table) throws SQLException {
        String sql = "SELECT to_regclass(?) IS NOT NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }
}