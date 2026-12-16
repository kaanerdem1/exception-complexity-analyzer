# Config tablosu → okuma → skor → yazım (smoke)

## DB’siz (her CI / lokal)

```bash
mvn -q compile exec:java -Dexec.mainClass=com.scanner.complexity.CodeAnalyzerConfigSmoke
```

Doğrular: `config_json` parse (golden fixture), parametre (`metric_max`) değişince skor, jar satırı mantığı (`artifact_id` → ayrı motor), measurement JSON.

## DB’li (Inventory + analyzer deploy)

### 1) Seed

```sql
-- Global
INSERT INTO env.code_analyzer_config (artifact_id, config_json, is_active, created_at)
VALUES (NULL, '<tam yaml ile aynı rules[] JSON>'::jsonb, true, now());

-- Jar override (örnek artifact_id = 99; ad env.artifact tablosunda)
INSERT INTO env.code_analyzer_config (artifact_id, config_json, is_active, created_at)
VALUES (99, '<sapma JSON>'::jsonb, true, now());
```

`config_json` içinde **jar adı yok** — yalnız `env.code_analyzer_config.artifact_id` → `env.artifact.id`.

### 2) Tarama

`db.enabled=true`, `complexity.enabled=true`, sınıf env’de `java_class.artifact_id` dolu olsun.

Log: `[CONFIG] Global config_id=…, jar override sayısı=…`

### 3) Doğrula

```sql
SELECT config_id, artifact_id, risk_score, quality_score,
       risk_inputs_json->'rescoreMeasurement' IS NOT NULL AS has_measurement
FROM env.code_analyzer_method_result
WHERE scan_run_id = :last_run
LIMIT 20;
```

Beklenti: skorlar DB config ile hesaplanmış; `config_id` global veya jar satırına uygun; yeni taramada `has_measurement = true`.

### Bilinen sınırlar

| Konu | Durum |
|------|--------|
| Jar **adı** config’te | Okunmaz; eşleşme `artifact_id` + FQCN → `java_class` |
| Mock kısa `rules[]` | Skor üretir ama yaml parity olmaz — Apply’da **tam liste** |
| `bands` | Parser yok; motor sabit bant |
| Config apply → otomatik tarama | Inventory backend; analyzer yalnız tarama çağrıldığında çalışır |