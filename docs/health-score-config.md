# Skor kataloğu konfigürasyonu — ortak sözleşme

Bu dosya **ortak kaynaktır** (üç repo agent’ı buna göre çalışır). Çelişen eski taslaklar buna uyarlanır.

**Güncel config kaynağı:** `env.code_analyzer_config` — ayrıntılı handoff: [code-analyzer-config-handoff.md](code-analyzer-config-handoff.md). Eski `health_score_catalog_version` kullanılmıyor.

| Repo | Rol |
|------|-----|
| `exception-complexity-analyzer` | PMD ölçüm + `HealthScoreEngine`; DB katalog; **rescore API/job** (PMD’siz) |
| `System-Inventory-Backend` | Config tablosu, Uygula API, rescore tetikleme |
| `System-Inventory-UI` | Analiz Konfigürasyonu (+ sonra jar override UI) |

**Şu an:** Yalnız sözleşme (markdown + DDL). **Uygulama kodu yazılmaz** ta ki §6 A1 açıkça başlatılana kadar.

---

## 0. Son kararlar (kilitli)

| # | Konu | Karar |
|---|------|--------|
| 1 | Kaynak gerçek | **Tek tablo** `env.health_score_catalog_version` + `config_json` (`yaml_text` yok) |
| 2 | Kolon seti | **`status` / `checksum` / `notes` yok.** Güncel = `ORDER BY applied_at DESC LIMIT 1` |
| 3 | Uygula | Yeni satır insert; eski satırlar kalır (silinmez). `applied_at` immutable; gizli alanlar korunur |
| 4 | Jar override tablosu | **Yok.** Ayrı `…_artifact_override` tablosu açılmaz |
| 5 | Artifact DB kolonu | **Hiçbir tabloya `artifact_id` kolonu eklenmez** (method_risk / scan_run / catalog_version dahil) |
| 6 | Jar sapması nerede | `config_json.artifact_overrides` — anahtar = `env.artifact.id` (string) |
| 7 | Jar nasıl bulunur (skor) | Mevcut zincir: `method_risk.java_method_id` → `java_method` → `java_class.artifact_id` → `env.artifact` |
| 8 | `enabled` | Analyzer skorda `enabled != false`; PMD XML aynı |
| 9 | `bands` | Snapshot’ta; Inventory pastası bağlanana kadar UI kilit/uyarı |
| 10 | Tarama↔config | Yalnız `catalog_version_id` (`exception_scan_run` + `method_risk_analyze`). **`catalog_checksum` yok** |
| 11 | Analyzer katalog | Tarama / rescore başı: DB güncel satır pin (`id`); yoksa jar-classpath fallback + log |
| 12 | Draft | Taramaya girmez |
| 13 | Skor motoru | **Yalnız analyzer.** Inventory ikinci motor kopyalamaz |
| 14 | Uygula sonrası skor | **PMD yok.** Measurement + `HealthScoreEngine` rescore → `method_risk_analyze` |
| 15 | Full tarama | Formül-only’de hedef değil; kod/ruleset/measurement eksikse full ölçüm |
| 16 | Sıra | Önce global rescore (A); jar UI/merge (B) sonra |

---

## 1. Hedef ürün akışı (kilitli)

```text
[UI] ağırlık / enabled (± jar sapması config_json içinde)
        → Uygula
        → health_score_catalog_version (yeni satır; güncel = en son applied_at)
        → Inventory Backend rescore tetikler
        → Analyzer rescore (PMD YOK)
              okur: method_risk measurement
              jar = java_method_id zinciri → artifact_id
              efektif = global rules ⊕ config_json.artifact_overrides[artifact_id]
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
| Measurement | Metrikler `risk_inputs_json`’da var. **`elseIfChain` yazılmıyor.** Hit / `lowWeight` / `omittedSignals` yok. `quality_inputs.rules` yalnız `drop>0` |
| Jar override in `config_json` | Yok |
| Uygula → hemen skor | Yok |

---

## 3. Şema — tek liste

| Tablo | Ne yapılır |
|-------|------------|
| **`env.health_score_catalog_version`** | **Tek yeni tablo.** `config_json` = global kurallar + isteğe `artifact_overrides`. Güncel = son `applied_at`. |
| **`env.exception_scan_run`** | Yalnız **`catalog_version_id`** |
| **`env.method_risk_analyze`** | Yalnız **`catalog_version_id`**. Skorlar burada. **`artifact_id` eklenmez** |
| **`env.artifact`** | Dokunulmaz |
| **`env.java_class`** | Dokunulmaz (`artifact_id` zaten var) |
| **`env.java_method`** | Dokunulmaz |

DDL: `sql/health_score_catalog_version.sql` (= Inventory `sql/env_ddl/…`).

**Yok:** `status`, `checksum`, `notes`, `yaml_text`, `catalog_checksum`, ayrı override tablosu, yeni `artifact_id` kolonları.

### 3.1 `config_json` (jar dahil)

```json
{
  "version": "health-v1.3",
  "priority_weights": { "critical": 10, "high": 6, "medium": 3, "low": 1 },
  "aggregation": { "w1": 50, "w2": 50 },
  "bands": {},
  "rules": [ { "id": "CyclomaticComplexity", "weight": 14, "enabled": true } ],
  "artifact_overrides": {
    "42": {
      "CyclomaticComplexity": { "weight": 20, "enabled": false }
    }
  }
}
```

`efektif kural = rules[id] ⊕ artifact_overrides[artifactId][id]` (yoksa global).

### 3.2 Measurement (rescore girdisi — A1 yazım)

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

- Hit listesi **tüm** isabetler; yalnız `quality_inputs.rules` yetmez  
- Eksik measurement → rescore skip; sessiz uydurma yok  

---

## 4. PMD’siz rescore (Phase A — önce)

### 4.1 Analyzer

1. Taramada measurement yaz (§3.2)  
2. Güncel katalog pin + `enabled` + `catalog_version_id`  
3. Rescore API/CLI/job (PMD yok)  
4. Inventory motor taşımaz  

### 4.2 Inventory (A1 bitince)

Uygula → rescore tetik → UI durum.

### 4.3 Test

Weight değiştir → Uygula → PMD yok → skor + `catalog_version_id` güncellendi.

---

## 5. Jar kırılımı (Phase B — A’dan sonra)

- UI: artifact seç → sapmaları `config_json.artifact_overrides`’a yaz → Uygula (yeni catalog satırı)  
- Rescore: `java_method_id` zinciriyle `artifact_id` bul → merge  
- `java_method_id` NULL → global + `unmatchedArtifact` sayacı  
- Yeni tablo / yeni `artifact_id` kolonu **yok**

---

## 6. Agent iş sırası

Kod **yalnız bu sıra ve açık başlatma ile.**

### A1 — Analyzer (önce)

- [ ] DB güncel (`applied_at DESC LIMIT 1`) + pin + classpath fallback  
- [ ] `enabled`  
- [ ] Measurement paketi  
- [ ] `catalog_version_id` yazımı  
- [ ] Rescore API/job + golden test  
- [ ] Endpoint/CLI notu  

**Bitince** Inventory bağlama.

### A2 — Inventory Backend — Uygula + rescore tetik + 403  
### A3 — Inventory UI — rescore UX  
### A4 — Ortak test (§4.3)  
### B — Jar: UI + `artifact_overrides` + analyzer merge  

---

## 7. Konfig ekranı

`Seçenekler → Analiz Konfigürasyonu` + role-gate.  
Phase A: global. Phase B: + jar sapması (aynı Uygula → aynı tablo).

---

## 8. Bilinçli dışarıda / riskler

| Risk | Kapı |
|------|------|
| İkinci skor motoru | Yasak |
| Hit’siz yaklaşık kalite rescore | Yasak |
| Ayrı jar override tablosu | **Yapılmayacak** |
| Herhangi bir yere yeni `artifact_id` kolonu | **Yapılmayacak** |
| `status` / `checksum` / `notes` / `catalog_checksum` | **Yapılmayacak** |
| `java_method_id` boş | Global; unmatched log |
| Eksik measurement | Skip + sayaç |

Açık (bloklamaz): rescore kapsamı — öneri latest per repo.

---

## 9. Faz özeti

| Faz | Ne |
|-----|-----|
| **A1** | Analyzer measurement + rescore |
| **A2–A3** | Inventory Uygula → rescore |
| **A4** | PMD’siz weight testi |
| **B** | Jar via `config_json.artifact_overrides` |
| **C** | Bantlar / label / PMD XML |

---

## 10. Checklist

### Analyzer

- [ ] DB güncel + pin + fallback  
- [ ] enabled / measurement / `catalog_version_id` / rescore  
- [ ] (B) `artifact_overrides` merge  

### Inventory Backend

- [ ] Uygula + seed + rescore tetik  
- [ ] (B) `artifact_overrides` Uygula’da korunur/yazılır  

### Inventory UI

- [x] Analiz Konfigürasyonu girişi  
- [ ] rescore UX  
- [ ] (B) jar sapması  

---

## 11. Özet

**Tek tablo; jar sapması `config_json.artifact_overrides` içinde; hiçbir yere `artifact_id` kolonu eklenmez. Skor jar’ı mevcut `java_method_id` zinciriyle bulunur. Önce PMD’siz rescore, sonra jar UI. Şu an yalnız sözleşme.**
