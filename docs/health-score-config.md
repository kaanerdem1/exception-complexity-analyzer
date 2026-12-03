# Skor kataloğu konfigürasyonu — ortak sözleşme

Bu dosya **ortak kaynaktır** (üç repo agent’ı buna göre çalışır). Çelişen eski taslaklar buna uyarlanır.

| Repo | Rol |
|------|-----|
| `exception-complexity-analyzer` | PMD ölçüm + `HealthScoreEngine`; DB katalog; **rescore API/job** (PMD’siz) |
| `System-Inventory-Backend` | Config tablosu, Uygula API, override API, rescore tetikleme |
| `System-Inventory-UI` | Analiz Konfigürasyonu (+ sonra jar override) |

**Şu an:** Yalnız sözleşme (markdown + DDL). **Uygulama kodu yazılmaz** ta ki §6 A1 açıkça başlatılana kadar.

---

## 0. Son kararlar (kilitli)

| # | Konu | Karar |
|---|------|--------|
| 1 | Kaynak gerçek | Tek tablo `env.health_score_catalog_version` + `config_json` (`yaml_text` yok) |
| 2 | Kolon seti | **`status` / `checksum` / `notes` yok.** Güncel = `ORDER BY applied_at DESC LIMIT 1` |
| 3 | Uygula | Yeni satır insert; eski satırlar olduğu gibi kalır (silinmez). `applied_at` immutable; gizli alanlar korunur |
| 4 | `enabled` | Analyzer skorda `enabled != false`; PMD XML aynı |
| 5 | `bands` | Snapshot’ta durur; Inventory pastası bağlanana kadar UI kilit/uyarı |
| 6 | Tarama↔config | Yalnız `catalog_version_id` (`exception_scan_run` + `method_risk_analyze`). **`catalog_checksum` yok** |
| 7 | Analyzer katalog | Tarama / rescore başı: DB güncel satır pin (`id`); yoksa jar fallback + log |
| 8 | Draft | Taramaya girmez |
| 9 | PMD XML | Pricing’den ayrı; detection sonra |
| 10 | Skor motoru | **Yalnız analyzer.** Inventory ikinci motor kopyalamaz |
| 11 | Uygula sonrası skor | **PMD yok.** Measurement + `HealthScoreEngine` rescore → `method_risk_analyze` |
| 12 | Full tarama | Formül-only değişiklikte hedef değil; kod/ruleset/measurement eksikse full ölçüm |
| 13 | Jar ağırlık | Global ⊕ artifact override; **rescore’dan sonra** (A → B) |
| 14 | Artifact bağı | `method_risk.java_method_id` → `java_method` → `java_class.artifact_id` → `env.artifact` |

---

## 1. Hedef ürün akışı (kilitli)

```text
[UI] ağırlık / enabled (± jar override)
        → Uygula
        → health_score_catalog_version (yeni satır; güncel = en son applied_at)
        → (+ jar override kaydı, Phase B)
        → Inventory Backend rescore tetikler
        → Analyzer rescore (PMD YOK)
              okur: method_risk measurement (metrik + hit…)
              efektif katalog = global ⊕ override(artifact)
              yazar: risk_score, quality_score, quality_inputs…, catalog_version_id
        → Katalog sağlığı anında yeni puanları gösterir
```

PMD yalnız: kod değişti / measurement eksik / ruleset-XML / measurement_schema bump.

---

## 2. Bugünkü durum (uygunsuzluk)

| Parça | Durum |
|-------|--------|
| UI global parametre | Var (başlangıç) |
| Config DDL | Inventory + analyzer SQL hizalı (§3); uygulama kodu yok |
| Analyzer DB güncel okuma | Yok (classpath YAML) |
| Rescore job/API | Yok |
| Measurement (rescore girdisi) | Metrikler `risk_inputs_json`’da var. **`elseIfChain` DB’ye yazılmıyor.** Hit listesi / `lowWeight` / `omittedSignals` yok. `quality_inputs.rules` yalnız `drop>0` |
| Jar override | Yok |
| Uygula → hemen skor | Yok |

---

## 3. Şema

### 3.1 Global — `env.health_score_catalog_version`

DDL: `sql/health_score_catalog_version.sql` (= Inventory `sql/env_ddl/…` ile aynı sözleşme)

| Kolon | Anlam |
|-------|--------|
| `id` | Sürüm PK |
| `version` | Etiket (örn. `health-v1.3`) |
| `config_json` | Tam snapshot — kaynak gerçek |
| `applied_at` | Uygulama anı; **güncel = en son** |
| audit | `create_*` / `update_*` |

**Yok:** `status`, `checksum`, `notes`, `yaml_text`. Partial unique yok.

### 3.2 Tarama bağı

- `exception_scan_run.catalog_version_id`
- `method_risk_analyze.catalog_version_id` (denormalize)

**Yok:** `catalog_checksum`.

### 3.3 Jar override (Phase B — henüz DDL yok; taslak)

```text
env.health_score_catalog_artifact_override
  id
  catalog_version_id   FK → health_score_catalog_version
  artifact_id          FK → env.artifact
  overrides_json       jsonb   -- { "CyclomaticComplexity": { "weight": 20, "enabled": false }, ... }
  applied_at           timestamptz
  audit…
  UNIQUE (catalog_version_id, artifact_id)
```

`efektif kural = global rule ⊕ overrides_json[ruleId]` (yoksa global).

### 3.4 Measurement (rescore girdisi)

Kanonik paket (yazım analyzer’da, A1):

```json
{
  "measurementSchema": 1,
  "excludedFromHealthScore": false,
  "omittedSignals": [],
  "signals": {
    "cyclomatic": 0,
    "cognitive": 0,
    "npath": 0,
    "ncss": 0,
    "parameters": 0,
    "nesting": 0,
    "elseIfChain": 0
  },
  "hits": [
    { "ruleName": "EmptyCatchBlock", "lowWeight": false }
  ],
  "emptyCatchBlocks": 0,
  "catalogVersionId": 12,
  "catalogSource": "db-current"
}
```

Kurallar:

- Hit listesi **tüm** isabetler (düşüş 0 dahil); yalnız `quality_inputs.rules` yetmez  
- Eksik/uyumsuz `measurementSchema` → satır rescore edilmez; sessiz uydurma yok  
- Eski satırlar: bir full tarama / backfill ile dolar  

---

## 4. PMD’siz rescore (Phase A — önce)

### 4.1 Analyzer

1. Taramada measurement paketi yaz (§3.4)  
2. Güncel katalog pin (`applied_at` en son) + `enabled` + `catalog_version_id` yaz  
3. Rescore API/CLI/job (PMD yok): measurement → efektif katalog → `HealthScoreEngine` → skor güncelle  
4. Inventory motor taşımaz; bu API’yi çağırır  

### 4.2 Inventory (analyzer A1 bitince)

1. Uygula → yeni satır  
2. Rescore tetikle  
3. UI: hesaplanıyor / tamam (full tarama şart değil)  

### 4.3 Test kabulü

Weight değiştir → Uygula → PMD yok → `method_risk` skor + `catalog_version_id` güncellendi.

---

## 5. Jar kırılımı (Phase B — A’dan sonra)

Override DDL + UI + rescore’ta artifact merge. `java_method_id` NULL → global + `unmatchedArtifact` sayacı.

---

## 6. Agent iş sırası

Kod **yalnız bu sıra ve açık başlatma ile.**

### A1 — Analyzer (önce)

- [ ] DB güncel satır (`applied_at DESC LIMIT 1`) + pin + jar fallback  
- [ ] `enabled`  
- [ ] Measurement paketi (`elseIfChain`, hits+lowWeight, schema)  
- [ ] `catalog_version_id` yazımı  
- [ ] Rescore API/job + golden test  
- [ ] Endpoint/CLI sözleşmesini markdown’a not  

**Bitince** Inventory bağlama.

### A2 — Inventory Backend

- [ ] Seed + Uygula  
- [ ] Rescore tetik  
- [ ] 403  

### A3 — Inventory UI

- [ ] Rescore UX metni  

### A4 — Ortak test (§4.3)

### B1 / B2 — Jar override (analyzer merge + Inventory tablo/UI)

---

## 7. Konfig ekranı

`Seçenekler → Analiz Konfigürasyonu` + role-gate.  
Phase A: global weight/tavan/ceza/enabled; bands kilit. Phase B: + jar.

---

## 8. Bilinçli dışarıda / riskler

| Risk | Kapı |
|------|------|
| İkinci skor motoru (Inventory) | Yasak |
| Hit’siz yaklaşık kalite rescore | Yasak |
| `status` / `checksum` / `notes` / `catalog_checksum` | **Yapılmayacak** |
| Eksik measurement | Skip + sayaç; gerekirse full tarama |
| `java_method_id` boş (jar) | Global; unmatched log |

Açık (bloklamaz): rescore kapsamı varsayılanı — öneri latest per repo.

---

## 9. Faz özeti

| Faz | Ne |
|-----|-----|
| **A1** | Analyzer measurement + rescore |
| **A2–A3** | Inventory Uygula → rescore |
| **A4** | PMD’siz weight testi |
| **B** | Jar override |
| **C** | Bantlar / label / PMD XML |

---

## 10. Checklist

### Analyzer

- [ ] DB güncel + pin + fallback  
- [ ] enabled / measurement / `catalog_version_id` / rescore  
- [ ] (B) artifact merge  

### Inventory Backend

- [ ] Uygula + seed + rescore tetik  
- [ ] (B) override  

### Inventory UI

- [x] Analiz Konfigürasyonu girişi  
- [ ] rescore UX  
- [ ] (B) jar  

---

## 11. Özet

**Güncel katalog = son `applied_at`; `status`/`checksum`/`notes` yok. Önce analyzer measurement + PMD’siz rescore; sonra jar override. Şu an yalnız sözleşme — uygulama kodu yok.**
