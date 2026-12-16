# Code analyzer config — ortak handoff (Inventory ↔ exception-complexity-analyzer)

Bu dosya **iki agent / iki repo** için tek sözleşmedir. Inventory: `docs/code-analyzer-jar-config-e2e.md` ile aynı akış. Eski `health_score_catalog_version` ve dosyadan YAML **kullanılmıyor**.

**Kaynak kod:** `main` (`71b6766+`). Feature branch kullanılmıyor.

---

## Soru–cevap (Inventory’nin 19 maddesi)

### A) Config okuma (DB)

| # | Soru | Cevap |
|---|------|--------|
| **A1** | Config şu an nereden yükleniyor? | **Tarama sırasında (öncelik):** DB `env.code_analyzer_config` (`CodeAnalyzerConfigLoader`, `ScannerApp` → `PostgresExporter.openHealthScoreScanContext()`). **Yedek:** classpath `/config/health-score-catalog.yaml` (`HealthScoreCatalog.loadDefault()`). Eski `health_score_catalog_version` / disk YAML override **yok**. |
| **A2** | `code_analyzer_config` okuma kodu / SQL? | `src/main/java/com/scanner/exception/db/CodeAnalyzerConfigLoader.java` — global: `is_active AND artifact_id IS NULL ORDER BY id DESC LIMIT 1`; jar: `is_active AND artifact_id IS NOT NULL`. |
| **A3** | Global vs jar seçimi? | `HealthScoreScanContext` + `PmdFileMetricsBuilder.buildMethod`: `fqcn = package + "." + class` → `PostgresExporter.lookupArtifactIdByFqcn` → aktif jar satırı varsa o `config_json`, yoksa global (`CodeAnalyzerCatalogBundle.engineForArtifact`). |
| **A4** | `artifact_id NULL` = global uyumlu mu? | **Evet**, Inventory DDL ile aynı. Analyzer jar map’i yalnız `artifact_id IS NOT NULL` satırlardan kurulur. |

### B) `config_json` sözleşmesi

| # | Soru | Cevap |
|---|------|--------|
| **B5** | Canonical örnek? | Tam motor: `src/main/resources/config/health-score-catalog.yaml`. DB smoke: `docs/fixtures/code-analyzer-config-golden.json` (tek kural örnek; prod için **tüm kurallar** yaml ile aynı set). |
| **B6** | Zorunlu üst alanlar? | Skor için: `version`, `priority_weights`, `aggregation`, `rules`. `bands` snapshot’ta kalabilir — **parser okumaz**. Başka zorunlu üst alan yok. |
| **B7** | `rules[]` alanları / isimlendirme? | Zorunlu: `id`. Metrik: `signal`, `metric_max` veya `metricMax`, `overflow_max` veya `overflowMax`. `enabled: false` → weight 0. Detay: `HealthScoreCatalog.readRule` / `parseFromMap`. |
| **B8** | `priority_weights` aralığı? | Tam sayı çarpan (10/6/3/1); 0–1 normalize **değil**. |
| **B9** | `aggregation.w1/w2`? | Bağımsız tam sayı; toplam 100 **şart değil** (varsayılan 50/50). `drill_worst_*` opsiyonel (3/5). |
| **B10** | `bands` key isimleri? | Parser **kullanmaz**. Skor bantları sabit: `HealthScoreEngine.qualityBand` / `complexityBand` (90/75/50/25 ve 24/49/74/89). YAML: `cok_iyi`, `complexity_reported`; Inventory camel fark etmez (şimdilik). |
| **B11** | Inventory örnek JSON deserialize? | **Evet:** `HealthScoreCatalog.parseJson`. Smoke için golden veya Inventory `snapshotToConfigJson` çıktısı; **tam skor parity** için tüm kurallar + `penalty`/`scale` violation kurallarında gerekli. |

### C) Yazım (`camr`)

| # | Soru | Cevap |
|---|------|--------|
| **C12** | `config_id` yazılıyor mu? | **Evet** (kolon varsa): `PostgresExporter.insertMethodRisks` ← `MethodMetric.codeAnalyzerConfigId()` — **metot başına**, jar/global seçimine göre. |
| **C13** | `artifact_id` on `camr`? | **Evet** (kolon varsa): skor anı `java_class.artifact_id` (`MethodMetric.scoringArtifactId()`). `java_method_id` insert sonrası DbMatcher ile; artifact skor anında FQCN lookup (eşleşme yoksa null → global config). |
| **C14** | Eksik iş listesi? | Bkz. §7 checklist. Rescore / measurement / `bands` DB’den — **sonra**. |

### D) Uyumluluk / diff

| # | Soru | Cevap |
|---|------|--------|
| **D15** | Inventory vs parser farkları? | Bkz. §4 tablo: `metricMax` (parser OK), `bands` (ignore), kural sayısı (kritik), `complexity` vs `complexity_reported` isim. |
| **D16** | Golden JSON yolu? | `docs/fixtures/code-analyzer-config-golden.json` — Inventory apply sonrası **tam liste** ile genişletilmeli. |

### E) Test & operasyon

| # | Soru | Cevap |
|---|------|--------|
| **E17** | Lokal test? | DB’ye global (+ isteğe jar) aktif satır seed → `db.enabled=true`, `complexity.enabled=true` → tarama → `SELECT config_id, artifact_id FROM env.code_analyzer_method_result WHERE scan_run_id=?`. |
| **E18** | Config yokken? | Log + classpath `health-score-catalog.yaml`; `config_id` = 0 / NULL. Fail-fast **yok** (isterseniz Phase 2). |
| **E19** | Config değişti, tarama yok? | Inventory **tam tarama** kuyruğa alır (exception + `complexity.enabled`). Yeni `scan_run` + güncel `config_id`. İsteğe `--rescore-scan-run-id` yalnız hızlı test/ops. |

---

## 1. Kaynak gerçek (kilitli)

| Konu | Karar |
|------|--------|
| Config tablosu | `env.code_analyzer_config` |
| Global | `is_active = true` AND `artifact_id IS NULL` |
| Jar override | `is_active = true` AND `artifact_id = ?` — **ayrı satır**, `artifact_overrides` JSON anahtarı **yok** |
| Uygula | Eski aktif → `is_active = false`; yeni insert |
| Skor motoru | Yalnız analyzer |
| Config değişince (Apply) | **Yeniden tam tarama** — exception akışının ardından karmaşıklık/PMD (mevcut `ScannerApp` düzeni). Ayrı rescore hattı **ürün varsayılanı değil** (sık olmayan iş; tek deploy). |
| Jar config | Aynı: Apply sonrası **git/repo tara → PMD → ölçüm → skor**; jar yalnızca skor anında `artifact_id` + config satırı ile seçilir. |
| `bands` | UI snapshot; motor sabit eşik (Phase C) |
| Artifact eşleşmedi | Tarama özeti / log uyarısı |

**2026-12-16 (güncelleme):** Operasyonel sadeleştirme — Inventory Apply → **complexity taraması tetikle**; `--rescore-scan-run-id` kodda kalır (ops/test), ana yol değil. UI: `docs/inventory-ui-agent-handoff.md`.

---

## 2. Inventory API

Base: `/api/code-analyzer-config` — `GET /active`, `GET /history`, `POST /apply`  
Backend: `codeAnalyzerConfigService.ts`, `codeAnalyzerConfigJson.ts`.

---

## 3. Analyzer kod haritası

| Bileşen | Dosya |
|---------|--------|
| DB yükleme | `src/main/java/com/scanner/exception/db/CodeAnalyzerConfigLoader.java` |
| Tarama bağlamı | `src/main/java/com/scanner/complexity/HealthScoreScanContext.java` |
| Bundle / jar map | `src/main/java/com/scanner/complexity/CodeAnalyzerCatalogBundle.java` |
| JSON parse | `src/main/java/com/scanner/complexity/HealthScoreCatalog.java` (`parseJson`, `parseFromMap`) |
| Metot skoru | `src/main/java/com/scanner/complexity/PmdFileMetricsBuilder.java` |
| Tarama açılışı | `src/main/java/com/scanner/exception/ScannerApp.java` (`db.enabled` → `openHealthScoreScanContext`) |
| DB yazım | `src/main/java/com/scanner/exception/db/PostgresExporter.java` (`config_id`, `artifact_id`) |

**Properties (`scanner.properties`):**

```properties
db.code_analyzer.config.table=env.code_analyzer_config
db.class.artifact.column=artifact_id
db.method.risk.table=env.code_analyzer_method_result
db.method.similarity.table=env.code_analyzer_method_similarity
```

---

## 4. Inventory `snapshotToConfigJson` — diff özeti

| Alan | Inventory | Analyzer | Not |
|------|-----------|----------|-----|
| `rules[].metricMax` | camel | `metricMax` / `metric_max` | OK |
| `bands.*` | camel keys | okunmuyor | UI only |
| Kural adedi | mock kısa | yaml ~110 | Apply’da tam set |
| Jar | ayrı DB satırı | ayrı DB satırı | OK |

---

## 5. Checklist

### Analyzer (`main`)

- [x] A1–A4, B5–B11 (parse + seçim)
- [x] C12–C13 yazım
- [ ] E17 pilot (Inventory + deploy ile)
- [x] Measurement (`risk_inputs_json.rescoreMeasurement`) + `--rescore-scan-run-id` / `CodeAnalyzerRescore`
- [ ] bands DB’den (Phase C)

### Inventory

- [ ] Faz 3 UI → Apply API
- [ ] Mapper: tam kural listesi; isteğe snake `metric_max`
- [ ] Katalog sağlığında `config_id` gösterimi (opsiyonel)

---

## Inventory’ye handoff (kısa)

1. Bu dosyadaki **§Soru–cevap** = 19 maddenin cevabı.  
2. Golden: `docs/fixtures/code-analyzer-config-golden.json` + **tam kurallar**.  
3. Deploy sonrası: Apply → tarama → `camr.config_id` doğrula.