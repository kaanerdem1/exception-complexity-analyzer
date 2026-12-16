package com.scanner.complexity;

import java.util.Map;

/** Tarama anındaki aktif global + jar config satırları. */
public final class CodeAnalyzerCatalogBundle {

    private final long globalConfigId;
    private final HealthScoreCatalog globalCatalog;
    private final HealthScoreEngine globalEngine;
    private final Map<Long, JarEntry> jars;

    public record JarEntry(long configId, HealthScoreCatalog catalog, HealthScoreEngine engine) { }

    public CodeAnalyzerCatalogBundle(long globalConfigId, HealthScoreCatalog globalCatalog,
                                     Map<Long, JarEntry> jars) {
        this.globalConfigId = globalConfigId;
        this.globalCatalog = globalCatalog;
        this.globalEngine = new HealthScoreEngine(globalCatalog);
        this.jars = jars == null ? Map.of() : Map.copyOf(jars);
    }

    /** Classpath YAML yedek; DB'de config_id yok. */
    public static CodeAnalyzerCatalogBundle classpathFallback() {
        HealthScoreCatalog catalog = HealthScoreCatalog.loadDefault();
        return new CodeAnalyzerCatalogBundle(0L, catalog, Map.of());
    }

    public long globalConfigId() {
        return globalConfigId;
    }

    public HealthScoreEngine globalEngine() {
        return globalEngine;
    }

    public HealthScoreEngine engineForArtifact(Long artifactId) {
        if (artifactId != null) {
            JarEntry jar = jars.get(artifactId);
            if (jar != null) {
                return jar.engine();
            }
        }
        return globalEngine;
    }

    public long configIdForArtifact(Long artifactId) {
        if (artifactId != null) {
            JarEntry jar = jars.get(artifactId);
            if (jar != null) {
                return jar.configId();
            }
        }
        return globalConfigId;
    }
}