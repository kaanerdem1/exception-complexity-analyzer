package com.scanner.complexity;

import com.github.javaparser.ParserConfiguration;
import com.scanner.complexity.AnalysisReport.ClassMetric;
import com.scanner.complexity.AnalysisReport.FileError;
import com.scanner.complexity.AnalysisReport.FileMetric;
import com.scanner.complexity.AnalysisReport.PmdViolationRow;
import com.scanner.complexity.RiskCalculator.Assessment;
import net.sourceforge.pmd.lang.ast.Node;
import net.sourceforge.pmd.lang.java.ast.ASTCompilationUnit;
import net.sourceforge.pmd.lang.java.ast.ASTConstructorDeclaration;
import net.sourceforge.pmd.lang.java.ast.ASTEnumConstant;
import net.sourceforge.pmd.lang.java.ast.ASTExecutableDeclaration;
import net.sourceforge.pmd.lang.java.ast.ASTFormalParameter;
import net.sourceforge.pmd.lang.java.ast.ASTFormalParameters;
import net.sourceforge.pmd.lang.java.ast.ASTMethodDeclaration;
import net.sourceforge.pmd.lang.java.ast.ASTSwitchLike;
import net.sourceforge.pmd.lang.java.ast.ASTTypeDeclaration;
import net.sourceforge.pmd.lang.java.metrics.JavaMetrics;
import net.sourceforge.pmd.lang.metrics.Metric;
import net.sourceforge.pmd.lang.metrics.MetricOptions;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PMD AST + JavaMetrics ile metod katalogu ve risk (JavaParser kullanılmaz). */
final class PmdFileMetricsBuilder {

    private PmdFileMetricsBuilder() {
    }

    static FileMetric build(String relativePath, String sourceText,
                            ParserConfiguration.LanguageLevel languageLevel,
                            List<PmdViolationRow> fileViolations, RiskCalculator riskCalculator,
                            boolean attachDuplicateHashes) {
        return build(relativePath, sourceText, languageLevel, fileViolations, riskCalculator, attachDuplicateHashes,
                Map.of(), "");
    }

    static FileMetric build(String relativePath, String sourceText,
                            ParserConfiguration.LanguageLevel languageLevel,
                            List<PmdViolationRow> fileViolations, RiskCalculator riskCalculator,
                            boolean attachDuplicateHashes, Map<String, MethodMetric> previousMethods,
                            String fileHash) {
        return build(relativePath, sourceText, languageLevel, fileViolations, riskCalculator, attachDuplicateHashes,
                previousMethods, fileHash, null);
    }

    static FileMetric build(String relativePath, String sourceText,
                            ParserConfiguration.LanguageLevel languageLevel,
                            List<PmdViolationRow> fileViolations, RiskCalculator riskCalculator,
                            boolean attachDuplicateHashes, Map<String, MethodMetric> previousMethods,
                            String fileHash, List<FileError> methodLevelErrors) {
        return PmdMetricsAligner.withParseSession(languageLevel, session -> {
            try {
                return DeepStack.callGrowing(() -> {
                    ASTCompilationUnit unit = session.parse(sourceText, relativePath);
                    return buildFromUnit(relativePath, sourceText, unit, fileViolations, riskCalculator,
                            attachDuplicateHashes, previousMethods, fileHash, methodLevelErrors);
                });
            } catch (VirtualMachineError overflow) {
                throw new RuntimeException(relativePath
                        + ": sözdizimi ağacı kurulamadı, metotlar ayrılamadı. Yığın 16MB, 32MB, 64MB ve 128MB denendi.",
                        overflow);
            }
        });
    }

    private static FileMetric buildFromUnit(String relativePath, String sourceText, ASTCompilationUnit unit,
                                            List<PmdViolationRow> fileViolations,
                                            RiskCalculator riskCalculator, boolean attachDuplicateHashes,
                                            Map<String, MethodMetric> previousMethods, String fileHash,
                                            List<FileError> methodLevelErrors) {
        String packageName = unit.getPackageName() == null ? "" : unit.getPackageName();
        MetricOptions options = MetricOptions.emptyOptions();
        List<ClassMetric> classes = new ArrayList<>();
        Map<String, MethodMetric> previous = previousMethods == null ? Map.of() : previousMethods;
        for (ASTTypeDeclaration type : unit.getTypeDeclarations().toList()) {
            addTypeAndNested(relativePath, type, typeLabel(type), packageName, sourceText, fileViolations, options,
                    riskCalculator, attachDuplicateHashes, previous, methodLevelErrors, classes);
        }
        List<MethodMetric> allMethods = classes.stream().flatMap(c -> c.methods().stream()).toList();
        int wmc = allMethods.stream().mapToInt(MethodMetric::cyclomaticComplexity).sum();
        int maxCc = allMethods.stream().mapToInt(MethodMetric::cyclomaticComplexity).max().orElse(0);
        int loc = allMethods.stream().mapToInt(MethodMetric::codeLines).sum();
        List<HealthScoreEngine.ClassScore> classScores = new ArrayList<>();
        for (ClassMetric type : classes) {
            int scoredLoc = type.methods().stream()
                    .filter(m -> !m.excludedFromHealthScore())
                    .mapToInt(MethodMetric::codeLines)
                    .sum();
            classScores.add(new HealthScoreEngine.ClassScore(
                    type.riskScore(), type.riskLevel(), "", type.qualityScore(), "", scoredLoc, List.of()));
        }
        HealthScoreEngine.FileScore fileScore = HealthScoreEngine.get().scoreFile(classScores);
        Assessment risk = new Assessment(fileScore.complexity(), fileScore.complexityLevel(), List.of());
        int methodsReused = (int) allMethods.stream().filter(MethodMetric::analysisReused).count();
        String resolvedFileHash = fileHash == null ? "" : fileHash;
        return new FileMetric(relativePath, packageName, unit.getEndLine(), loc, classes.size(), allMethods.size(),
                wmc, maxCc, risk.score(), risk.level(), risk.factors(), classes,
                HalsteadMetrics.EMPTY, 0, 0, 0, 0, 0, resolvedFileHash, false, methodsReused,
                fileScore.quality());
    }

    /** Üye, yerel ve anonim sınıflar kendi satırını alır. İsim Outer.Inner biçimindedir. */
    private static void addTypeAndNested(String relativePath, ASTTypeDeclaration type, String qualifiedName,
                                         String packageName, String sourceText, List<PmdViolationRow> fileViolations,
                                         MetricOptions options, RiskCalculator riskCalculator,
                                         boolean attachDuplicateHashes, Map<String, MethodMetric> previousMethods,
                                         List<FileError> methodLevelErrors, List<ClassMetric> classes) {
        List<ASTTypeDeclaration> nested = directNestedTypes(type);
        classes.add(buildType(relativePath, type, qualifiedName, packageName, nested, sourceText, fileViolations, options,
                riskCalculator, attachDuplicateHashes, previousMethods, methodLevelErrors));
        for (ASTTypeDeclaration child : nested) {
            addTypeAndNested(relativePath, child, qualifiedName + "." + typeLabel(child), packageName, sourceText,
                    fileViolations, options, riskCalculator, attachDuplicateHashes, previousMethods,
                    methodLevelErrors, classes);
        }
    }

    private static List<ASTTypeDeclaration> directNestedTypes(ASTTypeDeclaration type) {
        List<ASTTypeDeclaration> children = new ArrayList<>();
        for (ASTTypeDeclaration nested : type.descendants(ASTTypeDeclaration.class).toList()) {
            if (enclosingType(nested) == type) {
                children.add(nested);
            }
        }
        return children;
    }

    private static ASTTypeDeclaration enclosingType(ASTTypeDeclaration nested) {
        Node parent = nested.getParent();
        while (parent != null) {
            if (parent instanceof ASTTypeDeclaration type) {
                return type;
            }
            parent = parent.getParent();
        }
        return null;
    }

    /** Anonim sınıfta satır, enum sabitinde sabit adı. */
    private static String typeLabel(ASTTypeDeclaration type) {
        if (!type.isAnonymous()) {
            String name = type.getSimpleName();
            if (name != null && !name.isBlank()) {
                return name;
            }
        }
        Node parent = type.getParent();
        while (parent != null && !(parent instanceof ASTTypeDeclaration)) {
            if (parent instanceof ASTEnumConstant constant && constant.getName() != null) {
                return constant.getName();
            }
            parent = parent.getParent();
        }
        return "anon@" + type.getBeginLine();
    }

    private static ClassMetric buildType(String relativePath, ASTTypeDeclaration type, String qualifiedName,
                                         String packageName, List<ASTTypeDeclaration> nested, String sourceText,
                                         List<PmdViolationRow> fileViolations,
                                         MetricOptions options, RiskCalculator riskCalculator,
                                         boolean attachDuplicateHashes, Map<String, MethodMetric> previousMethods,
                                         List<FileError> methodLevelErrors) {
        java.util.LinkedHashMap<String, MethodMetric> methodsByLine = new java.util.LinkedHashMap<>();
        String className = qualifiedName;
        List<PmdViolationRow> ownViolations = violationsOutsideNested(fileViolations, nested);
        for (ASTExecutableDeclaration exec : type.getOperations().toList()) {
            MethodMetric built = measureMethod(relativePath, exec, sourceText, fileViolations, options,
                    riskCalculator, attachDuplicateHashes, packageName, className, previousMethods, methodLevelErrors);
            String lineKey = built.startLine() + "#" + built.name();
            MethodMetric previous = methodsByLine.get(lineKey);
            if (previous == null || methodSpan(built) > methodSpan(previous)) {
                methodsByLine.put(lineKey, built);
            }
        }
        List<MethodMetric> methods = new ArrayList<>(methodsByLine.values());
        int wmc = methods.stream().mapToInt(MethodMetric::cyclomaticComplexity).sum();
        int maxCc = methods.stream().mapToInt(MethodMetric::cyclomaticComplexity).max().orElse(0);
        double avg = methods.isEmpty() ? 0.0 : Math.round(wmc * 100.0 / methods.size()) / 100.0;
        int loc = methods.stream().mapToInt(MethodMetric::codeLines).sum();
        boolean record = "RECORD".equals(typeKind(type));
        List<HealthScoreEngine.MethodInput> inputs = new ArrayList<>();
        for (MethodMetric method : methods) {
            inputs.add(new HealthScoreEngine.MethodInput(
                    method.codeLines(), method.riskScore(), method.qualityScore(), method.excludedFromHealthScore()));
        }
        HealthScoreEngine.ClassScore classScore = HealthScoreEngine.get().scoreClass(
                inputs, hitsInRange(ownViolations, type.getBeginLine(), type.getEndLine()), record);
        boolean godClass = methods.stream().anyMatch(MethodMetric::godMethod)
                || ownViolations != null && ownViolations.stream()
                .anyMatch(v -> "GodClass".equals(v.ruleName()) && v.beginLine() >= type.getBeginLine()
                        && v.beginLine() <= type.getEndLine());
        return new ClassMetric(qualifiedName, typeKind(type), type.getBeginLine(), type.getEndLine(), methods.size(), 0,
                loc, 0, wmc, maxCc, avg, classScore.complexity(), classScore.complexityLevel(), classScore.notes(),
                methods, HalsteadMetrics.EMPTY, List.of(), 0.0, godClass, 0, 0, 0, 0, 0, classScore.quality());
    }

    /** İç sınıfın satırındaki ihlal dış sınıfın sınıf skoruna ikinci kez binmez. */
    private static List<PmdViolationRow> violationsOutsideNested(List<PmdViolationRow> violations,
                                                                List<ASTTypeDeclaration> nested) {
        if (violations == null || violations.isEmpty() || nested == null || nested.isEmpty()) {
            return violations;
        }
        List<PmdViolationRow> own = new ArrayList<>();
        for (PmdViolationRow row : violations) {
            if (!insideNested(row.beginLine(), nested)) {
                own.add(row);
            }
        }
        return own;
    }

    private static boolean insideNested(int line, List<ASTTypeDeclaration> nested) {
        for (ASTTypeDeclaration type : nested) {
            if (line >= type.getBeginLine() && line <= type.getEndLine()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Metot ölçümü 16 MB yığında yürür. Yetmezse 32, 64 ve 128 MB denenir.
     * Dört deneme de ölürse skor yazılmaz. Dosyanın sonraki metotları sürer.
     */
    private static MethodMetric measureMethod(String relativePath, ASTExecutableDeclaration exec, String sourceText,
                                               List<PmdViolationRow> fileViolations, MetricOptions options,
                                               RiskCalculator riskCalculator, boolean attachDuplicateHashes,
                                               String packageName, String className,
                                               Map<String, MethodMetric> previousMethods,
                                               List<FileError> methodLevelErrors) {
        MethodIdentity[] seen = new MethodIdentity[1];
        try {
            return DeepStack.callGrowing(() -> {
                seen[0] = MethodIdentity.capture(exec, sourceText);
                return buildMethod(relativePath, exec, sourceText, fileViolations, options, riskCalculator,
                        attachDuplicateHashes, packageName, className, previousMethods, methodLevelErrors);
            });
        } catch (VirtualMachineError overflow) {
            MethodIdentity id = seen[0] != null ? seen[0] : MethodIdentity.unknown(exec);
            recordMethodMetricFailure(methodLevelErrors, relativePath, className, id.signature, id.start, id.end,
                    overflow);
            return failedMethodStub(sourceText, id.name, id.kind, id.signature, id.returnType, id.start, id.end,
                    id.physical, id.arity, riskCalculator, attachDuplicateHashes);
        } catch (Exception e) {
            throw new RuntimeException(relativePath + ": " + e.getMessage(), e);
        }
    }

    private static final class MethodIdentity {
        final String name;
        final String kind;
        final String signature;
        final String returnType;
        final int start;
        final int end;
        final int physical;
        final int arity;

        private MethodIdentity(String name, String kind, String signature, String returnType, int start, int end,
                                int physical, int arity) {
            this.name = name;
            this.kind = kind;
            this.signature = signature;
            this.returnType = returnType;
            this.start = start;
            this.end = end;
            this.physical = physical;
            this.arity = arity;
        }

        static MethodIdentity capture(ASTExecutableDeclaration exec, String sourceText) {
            String name = exec.getName();
            String kind = exec instanceof ASTConstructorDeclaration ? "CONSTRUCTOR" : "METHOD";
            int arity = exec.getArity();
            String signature = methodSignature(exec);
            int start = exec.getBeginLine();
            int end = resolveMethodEndLine(sourceText, start, exec.getEndLine());
            int physical = Math.max(0, end - start + 1);
            return new MethodIdentity(name, kind, signature, returnType(exec), start, end, physical, arity);
        }

        static MethodIdentity unknown(ASTExecutableDeclaration exec) {
            int line = 0;
            try {
                line = exec.getBeginLine();
            } catch (VirtualMachineError ignored) {
                line = 0;
            }
            return new MethodIdentity("?", "METHOD", "?", "", line, line, 1, 0);
        }
    }

    private static MethodMetric buildMethod(String relativePath, ASTExecutableDeclaration exec, String sourceText,
                                            List<PmdViolationRow> fileViolations, MetricOptions options,
                                            RiskCalculator riskCalculator, boolean attachDuplicateHashes,
                                            String packageName, String className,
                                            Map<String, MethodMetric> previousMethods,
                                            List<FileError> methodLevelErrors) {
        String name = exec.getName();
        String kind = exec instanceof ASTConstructorDeclaration ? "CONSTRUCTOR" : "METHOD";
        int arity = exec.getArity();
        String signature = methodSignature(exec);
        int start = exec.getBeginLine();
        int end = resolveMethodEndLine(sourceText, start, exec.getEndLine());
        int physical = Math.max(0, end - start + 1);
        if (MethodAccessorFilter.isTrivialShortAccessor(kind, name, arity, physical)) {
            return skippedShortAccessor(exec, sourceText, name, kind, signature, arity, start, end, physical,
                    attachDuplicateHashes, packageName, className, previousMethods);
        }
        try {
            Integer cycloBox = measureParameter(() -> unboxOrZero(Metric.compute(JavaMetrics.CYCLO, exec, options)));
            Integer ncssBox = measureParameter(() -> unboxOrZero(Metric.compute(JavaMetrics.NCSS, exec, options)));
            Integer cognitiveBox = measureParameter(
                    () -> unboxOrZero(Metric.compute(JavaMetrics.COGNITIVE_COMPLEXITY, exec, options)));
            Integer npathBox = cycloBox != null && PmdHeavyMetricGuard.skipExplosiveMetrics(cycloBox)
                    ? PmdMetricsAligner.NPATH_CAP
                    : measureParameter(() -> BoundedNPath.compute(exec));
            PmdAstMethodStats.Stats stats = measureParameter(() -> PmdAstMethodStats.analyze(exec));
            Set<String> omitted = new LinkedHashSet<>();
            if (cycloBox == null) {
                omitted.add("cyclomaticComplexity");
            }
            if (cognitiveBox == null) {
                omitted.add("cognitiveComplexity");
            }
            if (npathBox == null) {
                omitted.add("npathComplexity");
            }
            if (ncssBox == null) {
                omitted.add("ncssCount");
            }
            if (stats == null) {
                omitted.add("maxNestingDepth");
            }
            int cyclo = cycloBox == null ? 0 : cycloBox;
            int ncss = ncssBox == null ? 0 : ncssBox;
            int cognitive = cognitiveBox == null ? 0 : cognitiveBox;
            int npath = npathBox == null ? 0 : npathBox;
            PmdAstMethodStats.Stats counted = stats == null ? PmdAstMethodStats.EMPTY : stats;
            // codeLines satırdır. Uzunluk skoru NCSS'te kalır; NCSS yoksa satır sayısı yedek olur.
            int codeLines = Math.max(countCodeLinesExcludingComments(sourceText, start, end), 1);
            int lengthForScore = ncss > 0 ? ncss : codeLines;

            MethodMetric skeleton = MethodMetric.withoutLegacyExtensions(
                    name, kind, signature, returnType(exec), start, end,
                    cyclo, physical, codeLines, counted.logicalStatements(), cognitive, counted.exitPoints(),
                    counted.catchClauses(), counted.switchCases(), 0, counted.lambdaCount(), counted.maxTryNestingDepth(),
                    counted.localVariableCount(), 0, counted.emptyCatchBlocks(), counted.catchExceptionOrThrowable(), 0,
                    0, counted.maxBooleanOperatorsInCondition(), counted.maxNestingDepth(), arity,
                    false, 0.0, RiskLevel.LOW, List.of(), null, "", "", npath, ncss);

            boolean trivialBody = stats != null && MethodAccessorFilter.isSingleStatementAccessor(
                    kind, name, arity, cyclo, counted.logicalStatements(), counted.exitPoints(),
                    counted.catchClauses(), counted.localVariableCount());
            HealthScoreScanContext scanCtx = HealthScoreScanContext.current();
            String fqcn = HealthScoreScanContext.fqcn(packageName, className);
            Long artifactId = scanCtx != null ? scanCtx.artifactIdForFqcn(fqcn) : null;
            HealthScoreEngine engine = scanCtx != null ? scanCtx.engineForArtifact(artifactId) : HealthScoreEngine.get();
            long configId = scanCtx != null ? scanCtx.configIdForArtifact(artifactId) : 0L;
            HealthScoreEngine.Signals signals = new HealthScoreEngine.Signals(
                    cyclo, cognitive, npath, lengthForScore, arity, counted.maxNestingDepth(),
                    counted.elseIfChain());
            List<HealthScoreEngine.Hit> hits = hitsInRange(fileViolations, start, end, exec);
            int emptyCatch = emptyCatchCount(hits, counted.emptyCatchBlocks());
            hits = withEmptyCatchHits(hits, emptyCatch);
            HealthScoreEngine.MethodScore health = engine.scoreMethod(
                    signals, hits, trivialBody, omitted);
            boolean god = !trivialBody && engine.godMethod(signals);

            PmdSourceMethodHashes.Hashes hashes = PmdSourceMethodHashes.fromSourceSlice(sourceText, start, end);
            // Cache katman 2: methodHash === bodyHash (gövde). structuralHash yalnız benzerlik.
            String bodyHash = hashes.bodyHash() == null ? "" : hashes.bodyHash();
            String methodHash = bodyHash;
            String structuralOut = attachDuplicateHashes ? hashes.structuralHash() : "";

            String cacheKey = className + "#" + signature;
            MethodMetric previous = previousMethods.get(cacheKey);
            String previousBody = previous == null ? ""
                    : (previous.methodHash() != null && !previous.methodHash().isEmpty()
                    ? previous.methodHash()
                    : previous.bodyHash() == null ? "" : previous.bodyHash());
            boolean reuse = previous != null && !bodyHash.isEmpty() && bodyHash.equals(previousBody);
            double complexity = health.complexity();
            RiskLevel level = health.complexityLevel();
            List<String> factors = new ArrayList<>(health.notes());
            if (!trivialBody && cycloBox != null) {
                factors.add(cycloFactor(cyclo));
            }
            if (!trivialBody && npathBox != null) {
                factors.add(npathFactor(cyclo, npath));
            }
            double quality = health.quality();
            boolean excluded = trivialBody;
            String catalogSource = configId > 0 ? "db" : "classpath";
            String measurementJson = HealthScoreMeasurement.toJson(
                    signals, hits, omitted, trivialBody, configId, catalogSource);
            String violationFlagsJson = ViolationFlagsJson.build(engine.catalog(), hits);
            String qualityInputsMerged = ViolationFlagsJson.mergeQualityFlags(
                    health.qualityInputsJson(), violationFlagsJson);
            boolean reuseScores = reuse && !previous.metricsImputed()
                    && previous.codeAnalyzerConfigId() == configId;
            if (reuseScores) {
                complexity = previous.riskScore();
                level = previous.riskLevel();
                factors = previous.riskFactors();
                quality = previous.qualityScore();
                excluded = previous.excludedFromHealthScore();
                god = previous.godMethod();
                qualityInputsMerged = ViolationFlagsJson.mergeQualityFlags(
                        previous.qualityInputsJson(), violationFlagsJson);
            }

            return new MethodMetric(name, kind, signature, returnType(exec), start, end, cyclo, physical, codeLines,
                    counted.logicalStatements(), cognitive, counted.exitPoints(), counted.catchClauses(), counted.switchCases(),
                    0, counted.lambdaCount(), counted.maxTryNestingDepth(), counted.localVariableCount(),
                    0, emptyCatch, counted.catchExceptionOrThrowable(),
                    0, 0, counted.maxBooleanOperatorsInCondition(), counted.maxNestingDepth(), arity, god,
                    complexity, level, factors, null, HalsteadMetrics.EMPTY, List.of(), List.of(), methodHash, reuse, List.of(),
                    bodyHash, structuralOut, npath, ncss, !omitted.isEmpty(), quality, excluded, qualityInputsMerged,
                    configId, artifactId, measurementJson, violationFlagsJson);
        } catch (VirtualMachineError e) {
            recordMethodMetricFailure(methodLevelErrors, relativePath, className, signature, start, end, e);
            return failedMethodStub(sourceText, name, kind, signature, returnType(exec), start, end, physical, arity,
                    riskCalculator, attachDuplicateHashes);
        }
    }

    /**
     * Bir sayım 16 MB'de taşarsa 32, 64 ve 128 MB denenir. Dördü de ölürse null döner.
     * Metot o sayım olmadan skorlanır.
     */
    private static <T> T measureParameter(DeepStack.Task<T> task) {
        try {
            return DeepStack.callGrowing(task);
        } catch (VirtualMachineError overflow) {
            return null;
        } catch (Exception e) {
            throw new RuntimeException(e.getMessage(), e);
        }
    }

    private static void recordMethodMetricFailure(List<FileError> sink, String relativePath, String className,
                                                  String signature, int startLine, int endLine, Throwable t) {
        if (sink == null) {
            return;
        }
        String detail = analysisFailureDetail(t);
        sink.add(new FileError(relativePath, "PMD metrics: " + detail, className, signature, startLine, endLine));
    }

    /**
     * Metot içi analiz başarısız. Skor yazılmaz; tabloda risk_level ölçülemedi olur.
     * Satır sayısı kaynaktan sayılır. Dallanma ve kalite uydurulmaz.
     */
    private static MethodMetric failedMethodStub(
            String sourceText,
            String name, String kind, String signature, String returnTypeLabel,
            int start, int end, int physical, int arity,
            RiskCalculator riskCalculator, boolean attachDuplicateHashes) {
        int codeLines = Math.max(countCodeLinesExcludingComments(sourceText, start, end), physical > 0 ? 1 : 0);
        java.util.ArrayList<String> factors = new java.util.ArrayList<>();
        factors.add("ölçülemedi: bu metot bitirilemedi (yığın veya bellek). Skor yazılmadı.");
        factors.add("PMD_ANALYSIS_INCOMPLETE: -Xss/-Xmx büyütün veya dosyayı hariç tutun. Daha geniş yığınla yeniden tarayınca gerçek metrik gelir.");

        PmdSourceMethodHashes.Hashes hashes = PmdSourceMethodHashes.fromSourceSlice(sourceText, start, end);
        String bodyHash = hashes.bodyHash() == null ? "" : hashes.bodyHash();
        String methodHash = bodyHash;
        String structuralOut = attachDuplicateHashes ? hashes.structuralHash() : "";
        // Bu koşuda metrik tamamlanamadı — önbellekten eski skoru yeniden kullanma.
        boolean reuse = false;

        return new MethodMetric(name, kind, signature, returnTypeLabel, start, end, 0, physical, codeLines,
                0,
                0,
                0, 0, 0,
                0, 0, 0, 0,
                0, 0, 0, 0,
                0, 0, 0,
                arity,
                false, 0, null, factors, null,
                HalsteadMetrics.EMPTY, List.of(), List.of(),
                methodHash, reuse, List.of(), bodyHash, structuralOut, 0, 0, true, 0, true, "{}", 0L, null, "", "");
    }

    private static String cycloFactor(int cyclo) {
        int decisions = Math.max(0, cyclo - 1);
        return "döngüsel karmaşıklık " + cyclo + ": 1 metoda giriştir, kalan " + decisions
                + " her if, for, while, do, foreach, catch, throw, switch case, &&, || ve üçlü ifadeden bir kez sayılır."
                + " İç içe derinlik değildir. " + metricCeilingText("CyclomaticComplexity", 17);
    }

    private static String npathFactor(int cyclo, int npath) {
        int countCap = BoundedNPath.scoreLimit();
        String how = " Metot 1 yolla başlar. Art arda if, döngü, && ve || yolları çarpar;"
                + " if-else ile switch kolları toplar. Satır sayısı değildir.";
        String scale = " Puan logaritmiktir: 1 yol 0, " + countCap + " yol NPath payının tamamı.";
        if (PmdHeavyMetricGuard.skipExplosiveMetrics(cyclo)) {
            return "npath: dallanma " + cyclo + " (>= " + PmdHeavyMetricGuard.CYCLO_HEAVY
                    + "), sayım yapılmadı, tavan " + countCap
                    + " yazıldı. Bu " + countCap + " gerçek yol sayısı değildir; NPath payının tamamı riske eklendi.";
        }
        if (npath >= countCap) {
            return "npath: yol sayısı sayım tavanı " + countCap
                    + " değerine vardı, sayım durdu." + how
                    + " " + countCap + " gerçek yol değil, durulan tavandır; NPath payının tamamı riske eklendi.";
        }
        int percent = (int) Math.round(Math.log(Math.max(1, npath)) / Math.log(countCap) * 100);
        return "npath: ölçülen yol sayısı " + npath + ", gerçek yoldur." + how + scale
                + " " + npath + " yol payın yüzde " + percent + "'i.";
    }

    private static String metricCeilingText(String ruleId, int fallback) {
        HealthScoreCatalog.Rule rule = HealthScoreEngine.get().catalog().find(ruleId);
        int max = rule == null || rule.metricMax() < 1 ? fallback : rule.metricMax();
        if (rule != null && rule.overflowMax() > max) {
            return "Pay " + max + " değerinde dolar; " + rule.overflowMax()
                    + " değerine kadar logaritmik artar.";
        }
        return "Skor tavanı " + max + ".";
    }

    private static String analysisFailureDetail(Throwable t) {
        if (t instanceof StackOverflowError) {
            return "Yığın taştı (stack overflow): ifade veya AST çok derin. "
                    + "Bu metot ölçülemedi. Dosyanın diğer metotları sürer.";
        }
        if (t instanceof OutOfMemoryError) {
            return "Bellek yetmedi (out of memory): bu metot ölçülürken heap doldu. "
                    + "Bu metot ölçülemedi. Dosyanın diğer metotları sürer.";
        }
        if (t == null) {
            return "unknown";
        }
        String msg = t.getMessage();
        if (msg != null && !msg.isBlank()) {
            return t.getClass().getSimpleName() + ": " + msg;
        }
        return t.getClass().getSimpleName();
    }

    /** 1–2 satır get/set/is: JavaMetrics, AST sayaç ve RiskCalculator yok. */
    private static MethodMetric skippedShortAccessor(ASTExecutableDeclaration exec, String sourceText,
                                                     String name, String kind, String signature, int arity,
                                                     int start, int end, int physical, boolean attachDuplicateHashes,
                                                     String packageName, String className,
                                                     Map<String, MethodMetric> previousMethods) {
        int loc = Math.max(1, Math.min(physical, MethodAccessorFilter.MAX_TRIVIAL_PHYSICAL_LINES));
        PmdSourceMethodHashes.Hashes hashes = PmdSourceMethodHashes.fromSourceSlice(sourceText, start, end);
        String bodyHash = hashes.bodyHash() == null ? "" : hashes.bodyHash();
        String methodHash = bodyHash;
        String structuralOut = attachDuplicateHashes ? hashes.structuralHash() : "";
        String cacheKey = className + "#" + signature;
        MethodMetric previous = previousMethods.get(cacheKey);
        String previousBody = previous == null ? ""
                : (previous.methodHash() != null && !previous.methodHash().isEmpty()
                ? previous.methodHash()
                : previous.bodyHash() == null ? "" : previous.bodyHash());
        boolean reuse = previous != null && !bodyHash.isEmpty() && bodyHash.equals(previousBody);
        return new MethodMetric(name, kind, signature, returnType(exec), start, end, 1, physical, loc,
                1, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, arity, false, 0.0, RiskLevel.LOW,
                List.of("excludedFromHealthScore=true"), null, HalsteadMetrics.EMPTY, List.of(), List.of(),
                methodHash, reuse, List.of(), bodyHash, structuralOut, 1, loc, false, 100, true, "{}", 0L, null, "", "");
    }

    /** PMD ihlali ile AST sayısından büyük olan. Skor ve tablo aynı adedi kullanır. */
    private static int emptyCatchCount(List<HealthScoreEngine.Hit> hits, int astCount) {
        int fromRules = 0;
        if (hits != null) {
            for (HealthScoreEngine.Hit hit : hits) {
                if ("EmptyCatchBlock".equals(hit.ruleName())) {
                    fromRules++;
                }
            }
        }
        return Math.max(fromRules, Math.max(0, astCount));
    }

    private static List<HealthScoreEngine.Hit> withEmptyCatchHits(List<HealthScoreEngine.Hit> hits, int total) {
        int present = 0;
        List<HealthScoreEngine.Hit> copy = new ArrayList<>();
        if (hits != null) {
            for (HealthScoreEngine.Hit hit : hits) {
                copy.add(hit);
                if ("EmptyCatchBlock".equals(hit.ruleName())) {
                    present++;
                }
            }
        }
        for (int i = present; i < total; i++) {
            copy.add(new HealthScoreEngine.Hit("EmptyCatchBlock"));
        }
        return copy;
    }

    private static List<HealthScoreEngine.Hit> hitsInRange(List<PmdViolationRow> violations, int start, int end) {
        return hitsInRange(violations, start, end, null);
    }

    private static List<HealthScoreEngine.Hit> hitsInRange(List<PmdViolationRow> violations, int start, int end,
                                                          ASTExecutableDeclaration exec) {
        if (violations == null || violations.isEmpty()) {
            return List.of();
        }
        List<HealthScoreEngine.Hit> hits = new ArrayList<>();
        for (PmdViolationRow row : violations) {
            if (row.beginLine() >= start && row.beginLine() <= end) {
                boolean sealedSwitch = exec != null
                        && "ExhaustiveSwitchHasDefault".equals(row.ruleName())
                        && sealedExhaustiveDefaultAt(exec, row.beginLine());
                hits.add(new HealthScoreEngine.Hit(row.ruleName(), sealedSwitch,
                        row.beginLine(), row.endLine()));
            }
        }
        return hits;
    }

    /** Sealed (enum değil) ve derleyici exhaustive sayıyorsa ihlal düşük ağırlığa iner. */
    private static boolean sealedExhaustiveDefaultAt(ASTExecutableDeclaration exec, int line) {
        for (ASTSwitchLike sw : exec.descendants(ASTSwitchLike.class)) {
            if (line < sw.getBeginLine() || line > sw.getEndLine()) {
                continue;
            }
            if (sw.hasDefaultCase() && sw.isExhaustive() && !sw.isEnumSwitch()) {
                return true;
            }
        }
        return false;
    }

    /**
     * PMD bitişi dosyanın içinde ve başlangıçtan sonraysa olduğu gibi kalır. Çoğu metot bu yoldadır.
     * PMD yalnız imza satırını verdiyse veya dosyada olmayan bir satır verdiyse gövde süslü parantezle bulunur.
     * Yorum, tırnak ve metin bloğundaki parantez derinliğe girmez. Kapanış yoksa dosyanın son satırı kullanılır.
     */
    static int resolveMethodEndLine(String sourceText, int startLine, int pmdEndLine) {
        if (sourceText == null || sourceText.isEmpty() || startLine < 1) {
            return Math.max(startLine, pmdEndLine);
        }
        String[] lines = sourceText.split("\n", -1);
        if (startLine > lines.length) {
            return startLine;
        }
        if (pmdEndLine > startLine && pmdEndLine <= lines.length) {
            return pmdEndLine;
        }
        int matched = matchMethodBraceEnd(lines, startLine);
        if (matched >= startLine) {
            return matched;
        }
        for (int i = lines.length - 1; i >= startLine - 1; i--) {
            if (!lines[i].trim().isEmpty()) {
                return i + 1;
            }
        }
        return startLine;
    }

    /** Kodun süslü parantezi. Yorum, karakter, metin ve metin bloğu atlanır. Bulunamazsa -1. */
    private static int matchMethodBraceEnd(String[] lines, int startLine) {
        int depth = 0;
        boolean bodyStarted = false;
        boolean blockComment = false;
        boolean textBlock = false;
        for (int i = startLine - 1; i < lines.length; i++) {
            String line = lines[i];
            int j = 0;
            int length = line.length();
            while (j < length) {
                if (textBlock) {
                    int end = textBlockEnd(line, j);
                    if (end < 0) {
                        j = length;
                        continue;
                    }
                    textBlock = false;
                    j = end;
                    continue;
                }
                if (blockComment) {
                    int end = line.indexOf("*/", j);
                    if (end < 0) {
                        j = length;
                        continue;
                    }
                    blockComment = false;
                    j = end + 2;
                    continue;
                }
                char ch = line.charAt(j);
                char next = j + 1 < length ? line.charAt(j + 1) : '\0';
                if (ch == '/' && next == '/') {
                    break;
                }
                if (ch == '/' && next == '*') {
                    blockComment = true;
                    j += 2;
                    continue;
                }
                if (ch == '"') {
                    if (j + 2 < length && line.charAt(j + 1) == '"' && line.charAt(j + 2) == '"') {
                        int end = textBlockEnd(line, j + 3);
                        if (end < 0) {
                            textBlock = true;
                            j = length;
                            continue;
                        }
                        j = end;
                        continue;
                    }
                    j = skipQuoted(line, j, '"');
                    continue;
                }
                if (ch == '\'') {
                    j = skipQuoted(line, j, '\'');
                    continue;
                }
                if (ch == '{') {
                    depth++;
                    bodyStarted = true;
                } else if (ch == '}' && bodyStarted) {
                    depth--;
                    if (depth == 0) {
                        return i + 1;
                    }
                }
                j++;
            }
        }
        return -1;
    }

    private static int skipQuoted(String line, int open, char quote) {
        for (int j = open + 1; j < line.length(); j++) {
            char ch = line.charAt(j);
            if (ch == '\\') {
                j++;
                continue;
            }
            if (ch == quote) {
                return j + 1;
            }
        }
        return line.length();
    }

    /** Kapanan metin bloğunun hemen sonrası. Satırda kapanış yoksa -1. */
    private static int textBlockEnd(String line, int from) {
        for (int j = from; j + 2 < line.length(); j++) {
            if (line.charAt(j) == '\\') {
                j++;
                continue;
            }
            if (line.charAt(j) == '"' && line.charAt(j + 1) == '"' && line.charAt(j + 2) == '"') {
                return j + 3;
            }
        }
        return -1;
    }

    /** Yorum ve boş satırları sayma — NCSS yoksa LOC yedek. */
    static int countCodeLinesExcludingComments(String source, int startLine, int endLine) {
        if (source == null || source.isEmpty() || startLine < 1 || endLine < startLine) {
            return 0;
        }
        String[] lines = source.split("\n", -1);
        int from = Math.min(startLine - 1, lines.length);
        int to = Math.min(endLine, lines.length);
        boolean inBlock = false;
        int count = 0;
        for (int i = from; i < to; i++) {
            String line = lines[i];
            StringBuilder code = new StringBuilder();
            for (int c = 0; c < line.length(); c++) {
                char ch = line.charAt(c);
                char next = c + 1 < line.length() ? line.charAt(c + 1) : '\0';
                if (inBlock) {
                    if (ch == '*' && next == '/') {
                        inBlock = false;
                        c++;
                    }
                    continue;
                }
                if (ch == '/' && next == '*') {
                    inBlock = true;
                    c++;
                    continue;
                }
                if (ch == '/' && next == '/') {
                    break;
                }
                code.append(ch);
            }
            if (!code.toString().trim().isEmpty()) {
                count++;
            }
        }
        return count;
    }

    private static int unboxOrZero(Integer value) {
        return value == null ? 0 : value;
    }

    private static int methodSpan(MethodMetric m) {
        return Math.max(0, m.endLine() - m.startLine());
    }

    /** Parser ile aynı yazım: getCoverPledge() / foo(String, int) — "N param" değil. */
    static String methodSignature(ASTExecutableDeclaration exec) {
        String name = exec.getName();
        ASTFormalParameters params = exec.getFormalParameters();
        if (params == null || params.size() == 0) {
            return name + "()";
        }
        StringBuilder sb = new StringBuilder(name).append('(');
        boolean first = true;
        for (ASTFormalParameter p : params) {
            if (!first) {
                sb.append(", ");
            }
            first = false;
            sb.append(formalTypeLabel(p));
            if (p.isVarargs()) {
                sb.append("...");
            }
        }
        return sb.append(')').toString();
    }

    private static String formalTypeLabel(ASTFormalParameter parameter) {
        try {
            if (parameter.getTypeNode() != null) {
                return simpleTypeName(parameter.getTypeNode().getTypeMirror().toString());
            }
        } catch (RuntimeException ignored) {
            // type resolution yoksa aşağı
        }
        return "Object";
    }

    private static String simpleTypeName(String type) {
        if (type == null || type.isEmpty()) {
            return "Object";
        }
        String trimmed = type.replace(" ", "");
        int generic = trimmed.indexOf('<');
        String raw = generic >= 0 ? trimmed.substring(0, generic) : trimmed;
        int dot = raw.lastIndexOf('.');
        String simple = dot >= 0 ? raw.substring(dot + 1) : raw;
        if (generic >= 0) {
            return simple + trimmed.substring(generic);
        }
        return simple;
    }

    private static String returnType(ASTExecutableDeclaration exec) {
        if (exec instanceof ASTMethodDeclaration method) {
            if (method.isVoid()) {
                return "void";
            }
            return method.getResultTypeNode().getTypeMirror().toString();
        }
        return "";
    }

    private static String typeKind(ASTTypeDeclaration type) {
        return switch (type.getXPathNodeName()) {
            case "InterfaceDeclaration" -> "INTERFACE";
            case "EnumDeclaration" -> "ENUM";
            case "RecordDeclaration" -> "RECORD";
            case "AnnotationTypeDeclaration" -> "ANNOTATION";
            default -> "CLASS";
        };
    }
}
