# Canlı coop koduna ihlal satır numaraları (port)

**Kaynak (referans):** `exception-complexity-analyzer` `main`, commit `f414777` (+ `1f21783` yalnız `use()` — coop’ta zaten varsa gerekmez).

**Hedef:** `/Users/kaanerdem/Desktop/system-code-analyzer-coop-branch@ee3a725afc1` (prod JAR bu ağaçtan).

Jar/config (`artifact_id`, `config_id`, DB catalog) **dokunulmaz**; yalnızca PMD ihlallerinin **satırı** DB JSON’larına ve measurement’a eklenir.

---

## DB şeması

Yeni kolon **yok**. Mevcut JSON alanları:

| Alan | Yeni içerik |
|------|-------------|
| `risk_inputs_json.violationFlags` | `{ "complexity": [...], "quality": [...] }` |
| `quality_inputs_json.flags` | Kalite ekseni violation listesi (satırlı) |
| `risk_inputs_json.rescoreMeasurement.hits[]` | `beginLine`, `endLine` (schema 1 hâlâ okunur; yeni taramalar schema 2) |

Eski `camr` satırları değişmez; **yeni tam tarama** sonrası dolur.

---

## Dosya listesi (minimal)

| Dosya | İşlem |
|-------|--------|
| `ViolationFlagsJson.java` | **Yeni** — `main`’den kopyala |
| `HealthScoreEngine.java` | `Hit` record → `beginLine`, `endLine` |
| `PmdFileMetricsBuilder.java` | `hitsInRange` satır aktar; `ViolationFlagsJson.build` + `mergeQualityFlags`; `MethodMetric` ctor’a `violationFlagsJson` |
| `MethodMetric.java` | Son alan: `violationFlagsJson` (+ tüm `new MethodMetric(...)` / `withImputed` / stub’lar) |
| `AnalysisReportJsonWriter.java` | `writeRiskInputs` içinde `violationFlags` yaz |
| `HealthScoreMeasurement.java` | `SCHEMA = 2`; hits’e satır; parse schema 1 ve 2 |
| `CodeAnalyzerConfigSmoke.java` | İsteğe smoke satır testi |

`PostgresExporter` / `ComplexityJson`: **değişiklik gerekmez** — zaten `riskInputs` / `quality_inputs_json` metottan gelir.

---

## macOS — patch ile dene (coop ≈ `f414777` öncesi `main` ise)

```bash
cd "/Users/kaanerdem/Desktop/system-code-analyzer-coop-branch@ee3a725afc1"
```

```bash
git status
```

```bash
git apply --check "/path/to/exception-complexity-analyzer/docs/patches/violation-line-numbers-f414777.patch"
```

`--check` temizse:

```bash
git am "/path/to/exception-complexity-analyzer/docs/patches/violation-line-numbers-f414777.patch"
```

Conflict çıkarsa patch’i bırak; aşağıdaki **manuel** adımları uygula (coop’ta sınıf adları / `MethodMetric` alan sırası farklı olabilir).

---

## Manuel port (özet)

1. **`HealthScoreEngine.Hit`** — üçüncü/dördüncü alan `int beginLine, int endLine`; eski ctor’lar `0, 0` verir.

2. **`PmdFileMetricsBuilder.hitsInRange`** — `new Hit(rule, sealed, row.beginLine(), row.endLine())`.

3. **`ViolationFlagsJson`** — tam dosyayı `main`’den al.

4. **`buildMethod`** (veya eşdeğeri) — skor sonrası:
   - `violationFlagsJson = ViolationFlagsJson.build(engine.catalog(), hits)`
   - `qualityInputsMerged = ViolationFlagsJson.mergeQualityFlags(health.qualityInputsJson(), violationFlagsJson)`
   - DB’ye giden `quality_inputs_json` = merged string.

5. **`MethodMetric`** — `violationFlagsJson` alanı; imputed/stub constructor’lara `""` ekle.

6. **`AnalysisReportJsonWriter.writeRiskInputs`** — `rescoreMeasurement` bloğundan sonra:
   ```java
   if (m.violationFlagsJson() != null && !m.violationFlagsJson().isBlank()) {
       w.name(ViolationFlagsJson.RISK_INPUTS_KEY);
       w.jsonValue(m.violationFlagsJson());
   }
   ```

7. **`HealthScoreMeasurement`** — yaz/oku satır; `measurementSchema` 2; geriye uyum schema 1.

---

## Derleme / smoke

```bash
mvn -q compile
```

```bash
mvn -q compile exec:java -Dexec.mainClass=com.scanner.complexity.CodeAnalyzerConfigSmoke
```

Prod JAR:

```bash
mvn -q package -DskipTests
```

---

## UI sözleşmesi

`docs/inventory-ui-agent-handoff.md` § “İhlal satırları (JSON)”.

---

## Sonra (opsiyonel)

Coop ağacını remote’a branch olarak push ederseniz, `main` ile diff’i burada birleştirebiliriz; prod kaynağı sizin desktop ağacı kalsın, `main` yalnız referans kalır.