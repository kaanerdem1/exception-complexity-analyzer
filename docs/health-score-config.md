# Skor kataloğu konfigürasyonu — ortak sözleşme

Bu dosya **ortak kaynaktır** (üç repo agent’ı buna göre çalışır). Çelişen eski taslaklar buna uyarlanır.

| Repo | Rol |
|------|-----|
| `exception-complexity-analyzer` | PMD ölçüm + `HealthScoreEngine`; DB katalog; **rescore API/job** (PMD’siz) |
| `System-Inventory-Backend` | Config tablosu, Uygula API, override API, rescore tetikleme |
| `System-Inventory-UI` | Analiz Konfigürasyonu (+ sonra jar override) |

**Şu an (bu tur):** Yalnız bu markdown güncellenir. **Kod yazılmayacak** ta ki iş sırası §9’da ilgili adıma gelinene kadar.

---

## 0. Son kararlar (kilitli)

| # | Konu | Karar |
|---|------|--------|
| 1 | Kaynak gerçek | Tek tablo `env.health_score_catalog_version` + `config_json` (yaml_text yok) |
| 2 | Uygula | Yeni `current`; eski `retired`; silme yok; `applied_at` immutable; gizli alanlar korunur |
| 3 | `enabled` | Analyzer skorda `enabled != false`; PMD XML aynı |
| 4 | `bands` | Snapshot’ta durur; Inventory pastası bağlanana kadar UI kilit/uyarı |
| 5 | Tarama↔config | `exception_scan_run.catalog_version_id` + `catalog_checksum` zorunlu; `method_risk_analyze` denormalize açık (`sql/health_score_catalog_version.sql`) |
| 6 | Analyzer katalog | Tarama başı DB `current` pin; yoksa jar fallback + log |
| 7 | Draft | Taramaya girmez |
| 8 | PMD XML | Pricing’den ayrı; detection Phase’te sonra |
| 9 | Skor motoru yeri | **Yalnız analyzer.** Inventory ikinci motor kopyalamaz |
| 10 | Uygula sonrası skor | **PMD yok.** Measurement + `HealthScoreEngine` rescore → `method_risk_analyze` güncelle |
| 11 | Eski “sonraki full tarama” | Formül-only değişiklikte **hedef değil**; kod/ruleset değişince full ölçüm |
| 12 | Jar bazlı ağırlık | Global ⊕ artifact override; **rescore’dan sonra** (A → B sırası) |
| 13 | Artifact bağı | `method_risk.java_method_id` → `java_class.artifact_id` → `env.artifact` |

---

## 1. Hedef ürün akışı (kilitli)

```text
[UI] ağırlık / enabled (± jar override)
        → Uygula
        → health_score_catalog_version (current)
        → (+ jar override kaydı, Phase B)
        → Inventory Backend rescore tetikler
        → Analyzer rescore (PMD YOK)
              okur: method_risk measurement (metrik + hit…)
              efektif katalog = global ⊕ override(artifact)
              yazar: risk_score, quality_score, quality_inputs…, catalog_* 
        → Katalog sağlığı anında yeni puanları gösterir
```

PMD yalnız: kod değişti / measurement eksik / ruleset-XML / measurement_schema bump.

---

## 2. Bugünkü durum (uygunsuzluk)

| Parça | Durum |
|-------|--------|
| UI global parametre | Var (başlangıç) |
| Config DDL | `sql/health_score_catalog_version.sql` main’de |
| Analyzer DB `current` okuma | Yok (classpath YAML) |
| Rescore job/API | Yok |
| Measurement paketi (rescore girdileri) | Kısmi: metrikler var; `elseIfChain` zayıf; kalite `rules[].id+hits` kısmen (drop>0); `lowWeight` yok |
| Jar override tablosu/UI | Yok |
| Uygula → hemen skor | Yok (“sonraki tarama” metni) |

---

## 3. Şema

### 3.1 Global — `env.health_score_catalog_version`

DDL: `sql/health_score_catalog_version.sql`

| Kolon | Anlam |
|-------|--------|
| `id`, `version`, `status` (`current`\|`retired`) | Sürüm |
| `config_json` | Tam snapshot (kaynak gerçek) |
| `checksum` | Formül kimliği |
| `notes`, `applied_at` (immutable), audit | — |

Partial unique: tek `current`.

### 3.2 Tarama bağı (mevcut DDL)

- `exception_scan_run.catalog_version_id`, `catalog_checksum`
- `method_risk_analyze.catalog_version_id`, `catalog_checksum` (denormalize)

### 3.3 Jar override (Phase B — henüz DDL yok; taslak)

Öneri (ince kayıt; tam katalog kopyası değil):

```text
env.health_score_catalog_artifact_override
  id
  catalog_version_id   FK → health_score_catalog_version (uygulanan global sürüm)
  artifact_id          FK → env.artifact
  overrides_json       jsonb   -- { "CyclomaticComplexity": { "weight": 20, "enabled": false }, ... }
  checksum             text
  applied_at           timestamptz
  audit…
  UNIQUE (catalog_version_id, artifact_id)
```

`efektif kural = global rule ⊕ overrides_json[ruleId]` (yoksa global).

### 3.4 Measurement (rescore girdisi — `risk_inputs_json` / genişletme)

Rescore için kanonik paket (yazım analyzer’da):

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
  "catalogVersion": "health-v1.3",
  "catalogChecksum": "…",
  "catalogSource": "db-current"
}
```

Kurallar:

- Hit listesi **tüm** isabetleri tutar (düşüş 0 olsa da); yalnız `quality_inputs.rules` özeti yetmez  
- Eksik/uyumsuz `measurementSchema` → o satır rescore edilmez (sessiz uydurma yok); full ölçüm veya “skipped” sayacı  
- Eski satırlar: bir kez full tarama / backfill ile paket dolar

---

## 4. PMD’siz rescore (Phase A — önce bu)

### 4.1 Analyzer sorumluluğu

1. Normal taramada measurement paketini yaz (§3.4)  
2. DB `current` pin + `enabled` + `scan_run`/`method_risk` catalog kolonları  
3. **Rescore API veya CLI/job** (PMD açılmaz):
   - Girdi: `catalog_version_id` (veya current), opsiyonel `scan_run_id` / repo filtresi  
   - Her `method_risk` satırı: measurement oku → efektif katalog → `HealthScoreEngine` → skor + `quality_inputs_json` güncelle + catalog_* yaz  
   - Çıktı: `{ rescored, skippedIncomplete, errors }`  
4. Inventory skor motoru **taşımaz**; sadece bu API’yi çağırır

### 4.2 Inventory sorumluluğu (Phase A bağlama — analyzer hazır deyince)

1. Uygula → yeni `current`  
2. Hemen analyzer rescore tetikle (sync veya job)  
3. UI: “Skorlar yeniden hesaplanıyor / tamam” (artık “sonraki full tarama şart” değil)  
4. Katalog sağlığı listeleri güncel `method_risk` okur

### 4.3 Test kabulü (Inventory’den)

1. Bilinen bir tarama measurement’lı satırlara sahip  
2. UI’da bir weight değiştir → Uygula  
3. PMD/process logunda full metrics tarama **yok**  
4. İlgili `method_risk` satırlarında `risk_score` / `quality_score` değişti; `catalog_version_id` yeni current  
5. Aynı measurement ile golden: analyzer birim testi “weight Δ → beklenen skor”

---

## 5. Jar bazlı kırılım (Phase B — A’dan sonra)

### 5.1 Ne yapılır

1. Override DDL (§3.3) + Backend CRUD  
2. UI: artifact seç → sapma düzenle → Uygula (global current’a bağlı)  
3. Rescore: satırın `java_method_id` → artifact → override merge  
4. `java_method_id` NULL: global formül; sayaç `unmatchedArtifact`

### 5.2 Yapılmaz

- Her jar için full `config_json` kopyası (gerekmez)  
- Inventory içinde skor motoru  
- Jar override için PMD

---

## 6. Agent iş sırası (entegrasyon)

Kod **bu sırayla**; markdown onayı sonrası.

### Adım A1 — Analyzer (bu repo) — **önce**

Kodlamaya başlanacak ilk iş burasıdır (kullanıcı “şimdilik kodlama” demediyse / bir sonraki turda).

- [ ] DB `current` yükle + pin + jar fallback  
- [ ] `enabled` skora bağla  
- [ ] Measurement paketini tarama yazımına ekle (`elseIfChain`, hits+lowWeight, schema)  
- [ ] `scan_run` / `method_risk` catalog kolonlarını doldur  
- [ ] Rescore API/job (PMD’siz) + golden test  
- [ ] Dokümana endpoint / CLI sözleşmesi not düş  

**Bitince:** Inventory agent’a haber — Backend bağlama başlar.

### Adım A2 — Inventory Backend

- [ ] Seed + Uygula API (global) — yoksa tamamla  
- [ ] Uygula sonrası analyzer rescore çağrısı  
- [ ] 403 role-gate  

### Adım A3 — Inventory UI

- [ ] Uygula metni: rescore (PMD’siz), full tarama değil  
- [ ] Durum: hesaplanıyor / bitti / eksik measurement  

### Adım A4 — Ortak test

- [ ] §4.3 kabul  

### Adım B1 — Analyzer

- [ ] Rescore’ta artifact override merge  

### Adım B2 — Inventory

- [ ] Override tablosu + API + UI jar kırılımı  
- [ ] Test: jar A weight ≠ jar B; PMD yok  

---

## 7. Konfig ekranı (UI)

Yer (kilitli): `Seçenekler → Analiz Konfigürasyonu` + role-gate.

Phase A: global weight / tavan / üst tavan / ceza / enabled; bands kilit.  
Phase B: + artifact override paneli.

---

## 8. Bilinçli dışarıda / riskler

| Risk | Kapı |
|------|------|
| Inventory’de ikinci skor motoru | Yasak — çift kaynak |
| Hit’siz yaklaşık kalite rescore | Yasak |
| Eski satırda eksik measurement | Rescore skip + sayaç; gerekirse bir full tarama |
| `java_method_id` boş (jar fazı) | Global; unmatched log |
| Uygula ortasında uzun rescore | Job + UI durum; pin’li katalog id’si job’a parametre |

Eksik kalan ürün kararı (bloklamaz, A1’de netleştir):

- Rescore kapsamı varsayılanı: **son başarılı scan_run’lar mı / tüm history mi?** Öneri: son N tarama veya “latest per repo”.

---

## 9. Faz özeti

| Faz | Ne | Repo |
|-----|-----|------|
| **A1** | Measurement + rescore API | analyzer |
| **A2–A3** | Uygula → rescore bağla + UI metni | Inventory |
| **A4** | PMD’siz weight testi | ortak |
| **B** | Jar override tablo/UI + merge | Inventory + analyzer |
| **C** | Bantlar Inventory’ye; faktör label; PMD XML (ayrı) | sonra |

---

## 10. Checklist (güncel)

### Analyzer

- [ ] DB current + pin + fallback  
- [ ] enabled  
- [ ] measurement paketi  
- [ ] catalog_* kolon yazımı  
- [ ] rescore API/job + test  
- [ ] (B) artifact override merge  

### Inventory Backend

- [ ] global Uygula + seed  
- [ ] rescore tetik  
- [ ] (B) override DDL/API  

### Inventory UI

- [x] Analiz Konfigürasyonu girişi  
- [ ] rescore UX metni  
- [ ] (B) jar override  

---

## 11. Tek cümlelik özet

**Önce analyzer’da measurement + PMD’siz rescore; Inventory Uygula bunu tetikler. Sonra jar override (global ⊕ artifact). Skor motoru yalnız analyzer’da. Bu turda yalnız sözleşme; kod A1 ile başlar.**
