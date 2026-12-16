# Deploy: scanner.properties + config tablosu (checklist)

Analyzer deploy’u **bu repodaki** `scanner.properties` (veya sunucuda `SCANNER_CONFIG` ile gösterilen aynı dosya) üzerinden yapılır. Inventory **skor kurallarını** bu dosyaya yazmaz; kurallar `env.code_analyzer_config` tablosundadır.

---

## “Her taramada DB’ye config için bakılır” — sunucuda ne gerekir?

Evet. Tarama başına bir kez config okuması için **sunucudaki** `scanner.properties` içinde (prod) şunlar **açık / dolu** olmalı:

```properties
db.enabled=true
complexity.enabled=true

db.url=jdbc:postgresql://...
db.user=...
db.password=...    # veya DB_USER / DB_PASSWORD ortam değişkeni

db.code_analyzer.config.table=env.code_analyzer_config
db.class.artifact.column=artifact_id

db.method.risk.table=env.code_analyzer_method_result
db.method.similarity.table=env.code_analyzer_method_similarity
```

- **Aynı PostgreSQL** Inventory ile (Apply’nin yazdığı config satırları burada).
- Config hiç değişmese bile **her yeni** `POST /api/scans` / tarama job’u yine **aktif** global + jar satırlarını DB’den yükler (Apply sonrası taramanın doğru `config_id` ile çalışması için).
- `db.enabled=false` ise config tablosuna **hiç** bakılmaz; skor için yedek: JAR içi `config/health-score-catalog.yaml`.

Ek bir “config polling” anahtarı yok; yukarıdaki ayarlar yeterli.

---

## İki tür “config” (karıştırmayın)

| Tür | Nerede | İçerik |
|-----|--------|--------|
| **Çalışma / deploy** | `scanner.properties` (sunucu) | DB URL, `db.enabled`, tablo adları, Bitbucket projeleri, `complexity.enabled` |
| **Skor kuralları** | `env.code_analyzer_config` (+ isteğe jar satırı `artifact_id`) | `config_json`: rules, weight, enabled, aggregation |
| **Yedek kural seti** | `src/main/resources/config/health-score-catalog.yaml` | DB’de aktif global yoksa |

Ağırlık ve jar override’ı `scanner.properties` içine **koymayın**.

---

## Jar nasıl seçilir?

- Tarama kapsamı: **repo** (`bitbucket.projects`, `includeRepos` …) — properties veya `POST /api/scans` body.
- Jar formülü: skor anında **FQCN → `java_class.artifact_id` →** aktif jar config satırı varsa o, yoksa global.
- Config JSON’da jar **adı** yok; `artifact_id` sayısal FK.

---

## Yapılacaklar (pratik liste)

### 1) DevOps / analyzer sunucusu (bu repo → deploy)

- [ ] Prod `scanner.properties`: `db.enabled=true`, `complexity.enabled=true`
- [ ] `db.url` Inventory ile aynı veritabanı
- [ ] `db.code_analyzer.config.table=env.code_analyzer_config`
- [ ] `db.class.artifact.column=artifact_id`
- [ ] `db.method.risk.table` / `db.method.similarity.table` Inventory DDL ile uyumlu
- [ ] Repo listesi (`bitbucket.projects` vb.) tanımlı
- [ ] JAR `--server` veya mevcut orchestration; Inventory `POST /api/scans` erişebilmeli

### 2) Inventory / veritabanı

- [ ] En az bir aktif **global** satır: `is_active=true`, `artifact_id IS NULL`, **tam** `rules[]` (yaml ile aynı set hedefi)
- [ ] Jar override: ayrı satır, `artifact_id = env.artifact.id`
- [ ] `java_class.artifact_id` jar skoru için dolu (eşleşmeyen sınıf → global config)

### 3) Inventory Backend

- [ ] `POST /api/code-analyzer-config/apply` → tabloya yaz (mevcut)
- [ ] Apply başarılı → **aynı** analyzer taramasını tetikle: `POST /api/scans` (Swagger’daki manuel akışın programatik hali)
- [ ] İsteğe `dbNote`: örn. `config apply id=…`
- [ ] Detay: `docs/inventory-backend-agent-handoff.md`

### 4) Inventory UI

- [ ] Uygula → tarama durumu (mevcut scan UI)
- [ ] Detay: `docs/inventory-ui-agent-handoff.md`

### 5) Doğrulama (staging, bir kez)

- [ ] Apply → tarama bitsin
- [ ] SQL: `docs/e2e-config-table-smoke.md`
- [ ] Lokal parser smoke (DB’siz): `mvn -q compile exec:java -Dexec.mainClass=com.scanner.complexity.CodeAnalyzerConfigSmoke`

---

## Inventory agent’ına tek cümle

> Config Apply sonrası analyzer’da normal taramayı `POST /api/scans` ile başlatın; analyzer sunucuda `db.enabled=true` ise her taramada `env.code_analyzer_config` okur. Detay: `docs/inventory-backend-agent-handoff.md` ve bu dosya.

---

## İlgili dosyalar

| Dosya | Amaç |
|-------|------|
| `scanner.properties` | Sunucu deploy şablonu (repo kökü) |
| `docs/code-analyzer-config-handoff.md` | Analyzer ↔ Inventory sözleşmesi |
| `docs/e2e-config-table-smoke.md` | E2E / smoke |