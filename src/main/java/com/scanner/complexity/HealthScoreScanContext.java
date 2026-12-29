package com.scanner.complexity;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Tarama sırasında DB config seçimi. {@link #open} ile açılır; worker thread'lerde aynı bundle kullanılır.
 */
public final class HealthScoreScanContext implements AutoCloseable {

    private static final ThreadLocal<HealthScoreScanContext> CURRENT = new ThreadLocal<>();

    private final CodeAnalyzerCatalogBundle bundle;
    private final Function<String, Long> artifactByFqcn;
    private final Map<String, Long> fqcnCache = new HashMap<>();

    private HealthScoreScanContext(CodeAnalyzerCatalogBundle bundle, Function<String, Long> artifactByFqcn) {
        this.bundle = bundle;
        this.artifactByFqcn = artifactByFqcn == null ? fqcn -> null : artifactByFqcn;
    }

    public static HealthScoreScanContext open(CodeAnalyzerCatalogBundle bundle,
                                              Function<String, Long> artifactByFqcn) {
        HealthScoreScanContext ctx = new HealthScoreScanContext(bundle, artifactByFqcn);
        CURRENT.set(ctx);
        return ctx;
    }

    /**
     * Paralel worker thread'inde üst thread'deki bağlamın aynı bundle / lookup ile kopyası.
     * Üst thread'de bağlam yoksa {@code null}.
     */
    public static HealthScoreScanContext forkFromCurrent() {
        HealthScoreScanContext parent = CURRENT.get();
        if (parent == null) {
            return null;
        }
        return open(parent.bundle, parent.artifactByFqcn);
    }

    public static HealthScoreScanContext current() {
        return CURRENT.get();
    }

    public CodeAnalyzerCatalogBundle bundle() {
        return bundle;
    }

    public Long artifactIdForFqcn(String fqcn) {
        if (fqcn == null || fqcn.isEmpty()) {
            return null;
        }
        return fqcnCache.computeIfAbsent(fqcn, artifactByFqcn);
    }

    public static String fqcn(String packageName, String qualifiedClassName) {
        if (qualifiedClassName == null || qualifiedClassName.isEmpty()) {
            return "";
        }
        if (packageName == null || packageName.isEmpty()) {
            return qualifiedClassName;
        }
        return packageName + "." + qualifiedClassName;
    }

    public HealthScoreEngine engineForArtifact(Long artifactId) {
        return bundle.engineForArtifact(artifactId);
    }

    public long configIdForArtifact(Long artifactId) {
        return bundle.configIdForArtifact(artifactId);
    }

  /** Sınıf / dosya rollup için global motor. */
    public HealthScoreEngine defaultEngine() {
        return bundle.globalEngine();
    }

    @Override
    public void close() {
        CURRENT.remove();
        fqcnCache.clear();
    }
}