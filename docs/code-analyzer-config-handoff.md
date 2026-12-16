# Code analyzer config — ortak handoff (Inventory ↔ exception-complexity-analyzer)

Bu dosya **iki agent / iki repo** için tek sözleşmedir. Inventory: `docs/code-analyzer-jar-config-e2e.md` ile aynı akış. Eski `health_score_catalog_version` ve dosyadan YAML **kullanılmıyor**.

**Son güncelleme:** analyzer branch `cursor/code-analyzer-config-align-8842` — DB okuma + `config_id` yazımı implementasyonu bu repoda.

---

## 1. Kaynak gerçek (kilitli)

| Konu | Karar |
|------|--------|
| Config tablosu | `env.code_analyzer_config` |
| Global | `is_active = true` AND `artifact_id IS NULL` (en fazla bir satır — partial unique index) |
| Jar override | `is_active = true` AND `artifact_id = ?` (her jar için en fazla bir aktif satır) |
| Uygula | Eski aktif → `is_active = false`; yeni satır insert |
| Jar sapması | **Ayrı satır**; tek `config_json` içinde `artifact_overrides` **yok** |
| Skor motoru | Yalnız analyzer |
| Config değişince | **Yeniden tarama** gerekir (rescore sonra) |

---

## 2. Inventory API (yazan taraf)

Base: `/api/code-analyzer-config`

- `GET /active?artifactId=art-356`
- `GET /history?artifactId=...`
- `POST /apply` → `personId`, `artifactIds[]`, `snapshot` (camelCase UI)

Kaynak: `System-Inventory-Backend` — `codeAnalyzerConfigService.ts`, `codeAnalyzerConfigJson.ts`.

---

## 3. Analyzer: config okuma (implementasyon)

**Sınıf:** `com.scanner.exception.db.CodeAnalyzerConfigLoader`  
**Açılış:** `PostgresExporter.openHealthScoreScanContext()` — tarama öncesi `ScannerApp` içinde try-with-resources.

**SQL (Inventory semantiği):**

```sql
-- Global
SELECT id, config_json FROM env.code_analyzer_config
 WHERE is_active = true AND artifact_id IS NULL
 ORDER BY id DESC LIMIT 1;

-- Tüm aktif jar satırları
SELECT id, artifact_id, config_json FROM env.code_analyzer_config
 WHERE is_active = true AND artifact_id IS NOT NULL;
```

**Seçim (metot skoru):**

```text
artifactId = SELECT java_class.artifact_id WHERE fqcn = ?   -- önbellekli
if artifactId != null && aktif jar config varsa → o config
else → global config
```

**Fallback:** Tablo yok / aktif global yok → classpath `health-score-catalog.yaml` + `config_id` yazılmaz (0/null).

**Properties:**

```properties
db.code_analyzer.config.table=env.code_analyzer_config
db.class.artifact.column=artifact_id
db.method.risk.table=env.code_analyzer_method_result
db.method.similarity.table=env.code_analyzer_method_similarity
```

---

## 4. `config_json` sözleşmesi (deserialize)

**Parser:** `HealthScoreCatalog.parseJson(String)` / `parseFromMap(Map)` — SnakeYAML ile uyumlu alanlar.

### Zorunlu / kullanılan

| Üst seviye | Analyzer |
|------------|----------|
| `version` | Evet |
| `priority_weights` | Evet (`critical`/`high`/`medium`/`low` tam sayı; 10/6/3/1) |
| `aggregation` | `w1`, `w2` (toplam 100 şart değil); `drill_worst_classes`, `drill_worst_methods` opsiyonel (default 3/5) |
| `rules` | Evet |
| `bands` | **Okunmuyor** (UI/envanter için saklanır); skor bantları kodda sabit |

### `rules[]` — isimlendirme

| Alan | Parser kabul |
|------|----------------|
| `id`, `axis`, `scope`, `kind`, `concept`, `signal`, `priority`, `weight` | düz |
| `metric_max` **veya** `metricMax` | Evet |
| `overflow_max` **veya** `overflowMax` | Evet |
| `skip_on_record` **veya** `skipOnRecord` | Evet |
| `enabled: false` | Kural `weight = 0` (skordan çıkar) |
| `aliases`, `penalty`, `scale` | YAML ile aynı |

### Inventory `snapshotToConfigJson` farkları

| Konu | Inventory | Analyzer | Aksiyon |
|------|-----------|----------|---------|
| `rules[].metricMax` | camel | `metric_max` veya `metricMax` | Mapper snake önerilir; parser ikisini okur |
| `bands.complexity` | camel | okunmuyor | UI için kalabilir |
| `bands.quality.cokIyi` | camel | okunmuyor | Skor etkilenmez |
| Kural listesi | mock kısa | yaml ~110 kural | **Prod parity:** apply’da tam liste |
| Jar | ayrı satır | ayrı satır | OK |

---

## 5. Yazım — `code_analyzer_method_result`

| Kolon | Davranış |
|-------|----------|
| `config_id` | Kullanılan `code_analyzer_config.id` (kolon varsa) |
| `artifact_id` | Skor anında çözülen `java_class.artifact_id` (kolon varsa; `java_method_id` ile tutarlı olmalı) |
| `java_method_id` | Mevcut DbMatcher |

---

## 6. Golden fixture

Dosya: `docs/fixtures/code-analyzer-config-golden.json` (repo’da; `src/test/` gitignore)  
Kaynak: `src/main/resources/config/health-score-catalog.yaml` tam kural listesinin snake_case JSON’a çevrilmiş hali (UI apply hedefi).

Kısa smoke örneği (tek kural) — bkz. fixture dosyası.

---

## 7. Uçtan uca “done” (analyzer)

- [x] DB’den aktif global + jar config okuma (kod)
- [x] `config_json` deserialize (camel/snake + `enabled`)
- [x] Metot skorunda jar seçimi (`fqcn` → `artifact_id`)
- [x] `camr.config_id` (+ isteğe `artifact_id`) yazımı
- [ ] Inventory deploy + UI Apply + pilot tarama doğrulama
- [ ] `bands` Inventory’den skora bağlama (Phase sonra)
- [ ] PMD’siz rescore (Phase sonra)

---

## 8. Pilot test

1. Inventory: global Apply → `G = id`
2. Jar `artifact_id = 356`: jar Apply → `J = id`
3. Analyzer properties + deploy
4. Repo taraması
5. SQL: `java_class.artifact_id = 356` metotlarında `config_id = J`, diğerlerinde `G`
6. Jar’da farklı `CyclomaticComplexity.weight` → tarama sonrası skor farkı

Config Apply sonrası tarama yoksa eski `config_id` — beklenen.

---

## Inventory’ye handoff (özet)

1. **Golden:** `src/test/resources/fixtures/code-analyzer-config-golden.json` + tam kural listesi parity (`mockCatalog.ts` ↔ yaml).
2. **Mapper:** DB’ye yazarken `metric_max`/`overflow_max` snake; `globals.version` → kök `version`; jar = ayrı apply satırı.
3. **Analyzer sıra:** Bu branch merge → deploy → Inventory Faz 3 API bağla → pilot jar test.
4. **Sizin deploy sonrası:** `GET /active` ile dönen `config_json` ile golden karşılaştırma smoke testi.