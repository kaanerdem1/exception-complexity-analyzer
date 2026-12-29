# İhlal satır numaraları — class class (coop / canlı ağaç)

Patch kullanma. **Kaynak:** bu repo `main` (`src/main/java/...`). Coop’ta aynı paket yolları varsayılır.

**Dokunulmayan sınıflar:** `ScannerApp`, `PostgresExporter`, `CodeAnalyzerConfigLoader`, `HealthScoreScanContext`, `HealthScoreEngine` skor metodu gövdesi, jar `artifact_id` seçimi.

**DB:** yeni kolon yok. `risk_inputs_json` + `quality_inputs_json` güncellenir.

---

## 1. YENİ — `ViolationFlagsJson.java`

Dosyanın tamamını `main`’den kopyala:

`src/main/java/com/scanner/complexity/ViolationFlagsJson.java`

---

## 2. `HealthScoreEngine.java`

`Hit` record’unu genişlet (skor mantığı aynı; sadece taşıyıcı alan):

**Önce (coop):**
```java
public record Hit(String ruleName, boolean lowWeight) {
    public Hit(String ruleName) {
        this(ruleName, false);
    }
}
```

**Sonra:**
```java
public record Hit(String ruleName, boolean lowWeight, int beginLine, int endLine) {
    public Hit(String ruleName) {
        this(ruleName, false, 0, 0);
    }

    public Hit(String ruleName, boolean lowWeight) {
        this(ruleName, lowWeight, 0, 0);
    }
}
```

---

## 3. `PmdFileMetricsBuilder.java`

### 3a) `hitsInRange` — PMD satırını `Hit`’e aktar

`hits.add(new HealthScoreEngine.Hit(row.ruleName(), sealedSwitch));`

→

```java
hits.add(new HealthScoreEngine.Hit(row.ruleName(), sealedSwitch,
        row.beginLine(), row.endLine()));
```

### 3b) `buildMethod` (skor hesaplandıktan sonra, `MethodMetric` dönmeden önce)

`measurementJson` satırının hemen altına:

```java
String violationFlagsJson = ViolationFlagsJson.build(engine.catalog(), hits);
String qualityInputsMerged = ViolationFlagsJson.mergeQualityFlags(
        health.qualityInputsJson(), violationFlagsJson);
```

DB’ye giden kalite JSON’u artık `health.qualityInputsJson()` değil **`qualityInputsMerged`**.

Reuse/cache dalında skorları önceki satırdan alıyorsan, kaliteyi yine merge et:

```java
qualityInputsMerged = ViolationFlagsJson.mergeQualityFlags(
        previous.qualityInputsJson(), violationFlagsJson);
```

Ana `return new MethodMetric(...)` çağrısında:

- quality parametresi: `qualityInputsMerged`
- sonda iki string: `measurementJson`, **`violationFlagsJson`** (coop’ta sonda yalnız `measurementJson` varsa bir `""` / alan daha ekle)

### 3c) Stub constructor’lar (`failedMethodStub`, trivial accessor stub, vb.)

`MethodMetric` son argümanları coop’taki gibi `..., configId, artifactId, measurementJson` ise sonuna `, ""` veya `, violationFlagsJson` ekle — **tüm** `new MethodMetric(...)` çağrılarını derleyici hata verene kadar güncelle.

---

## 4. `MethodMetric.java`

Record’un **son alanı**:

```java
String rescoreMeasurementJson,
/** {@link ViolationFlagsJson}; risk_inputs violationFlags. */
String violationFlagsJson) {
```

Compact ctor’da:

```java
violationFlagsJson = violationFlagsJson == null ? "" : violationFlagsJson;
```

`withImputed` ve `withoutLegacyExtensions` içindeki `new MethodMetric(...)` — sonda `..., rescoreMeasurementJson, violationFlagsJson`.

`withoutLegacyExtensions` stub sonu (main):

```java
..., 0L, null, "", "");
```

Coop’ta `rescoreMeasurement` yoksa: son alanlar sizin sıranıza göre `..., "", "")` veya yalnızca `violationFlagsJson` eklenir.

---

## 5. `AnalysisReportJsonWriter.java`

`writeRiskInputs` içinde `rescoreMeasurement` bloğundan **hemen sonra**:

```java
if (m.violationFlagsJson() != null && !m.violationFlagsJson().isBlank()) {
    w.name(ViolationFlagsJson.RISK_INPUTS_KEY);
    w.jsonValue(m.violationFlagsJson());
}
```

(Bu blok DB `risk_inputs_json` üretir; `ComplexityJson.riskInputs` bunu kullanır.)

İsteğe rapor JSON’u için aynı dosyada `writeMethod` risk bölümünde de aynı `violationFlags` eklentisi varsa main ile diff al.

---

## 6. `HealthScoreMeasurement.java` (coop’ta dosya varsa)

| Yer | Değişiklik |
|-----|------------|
| `SCHEMA` | `1` → `2` |
| `toJson` hits döngüsü | `beginLine` / `endLine` ekle (`> 0` ise) |
| `parseFromRiskInputs` | `measurementSchema` **1 ve 2** kabul et; hits okurken `beginLine`/`endLine` (yoksa 0) |

Coop’ta rescore/measurement **yoksa** bu dosyayı atlayabilirsin; `violationFlags` yine çalışır.

---

## 7. İsteğe — `CodeAnalyzerConfigSmoke.java`

Satır + `ViolationFlagsJson` smoke testi (main’deki `f414777` ekleri).

---

## JSON çıktı (UI / DB)

**`risk_inputs_json.violationFlags`:**
```json
{
  "complexity": [{ "ruleId": "...", "ruleName": "...", "beginLine": 10, "endLine": 10, "lowWeight": false }],
  "quality": []
}
```

**`quality_inputs_json.flags`:** `violationFlags.quality` kopyası.

Sentetik `EmptyCatchBlock` hit’leri (`new Hit("EmptyCatchBlock")` satırsız) → `beginLine` yazılmaz.

---

## Bu repoda diff için

Yalnızca yukarıdaki dosyaları coop ile karşılaştır:

```text
src/main/java/com/scanner/complexity/ViolationFlagsJson.java          (yeni)
src/main/java/com/scanner/complexity/HealthScoreEngine.java           (Hit)
src/main/java/com/scanner/complexity/PmdFileMetricsBuilder.java
src/main/java/com/scanner/complexity/MethodMetric.java
src/main/java/com/scanner/complexity/AnalysisReportJsonWriter.java
src/main/java/com/scanner/complexity/HealthScoreMeasurement.java      (varsa)
```

`main` şu an bu haliyle pushlu; Mac’te:

```bash
diff -ru \
  "/Users/kaanerdem/Desktop/system-code-analyzer-coop-branch@ee3a725afc1/src/main/java/com/scanner/complexity" \
  "/path/to/exception-complexity-analyzer/src/main/java/com/scanner/complexity"
```

Deploy sonrası **tam karmaşıklık taraması** gerekir (eski satırlarda `violationFlags` yok).