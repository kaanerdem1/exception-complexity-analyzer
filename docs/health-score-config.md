# Skor kataloğu konfigürasyonu — ortak sözleşme

Bu dosya **ortak kaynaktır** (üç repo). Çelişen eski taslaklar buna uyarlanır.

| Repo | Rol |
|------|-----|
| `exception-complexity-analyzer` | PMD + skor motoru; DB `current` katalogu okuyup `method_risk_analyze` yazar |
| `System-Inventory-Backend` | Tek versioned config tablosu, Uygula API |
| `System-Inventory-UI` | Gizli konfig ekranı (Seçenekler → Analiz Konfigürasyonu) |

Hedef akış:

```text
Önyüz ağırlık/tavan düzenler
        → Uygula
        → tek tabloda yeni current (config_json = tam snapshot)
        → önceki current → retired (salt okunur)
        → analyzer bir sonraki taramada DB current okur (pin)
        → skorları o formülle yazar
        → Katalog sağlığı / servis detayı yeni puanları gösterir
```

**Kısıt:** Başka tabloya kolon eklenmez (`method_risk_analyze`, `exception_scan_run` ALTER yok).  
Kapılar (§0) kapanmadan kod yazılmaz.

---

## 0. Kod yazmadan önce kapı listesi

| # | Kapı | Karar (kilitli) |
|---|------|------------------|
| 1 | Uygula | Tam snapshot; UI’da görünmeyen alanlar korunur. Yeni `current`, eskisi `retired`. Silme yok. `applied_at` immutable. |
| 2 | `enabled` | Snapshot’ta kalır. Analyzer skorda yalnız `enabled != false` kuralları kullanır; PMD XML aynı. |
| 3 | `bands` | Snapshot’ta durur. Phase 1’de Inventory pasta eşikleri sabitse UI bantları **kilitli / uyarı**. Weight/tavan/ceza düzenlenir. |
| 4 | Tarama↔config | Başka tabloya kolon yok. Scan **start** + immutable `applied_at` lookup (§3.3). İsteğe bağlı iz: mevcut `risk_inputs_json` içine version/checksum/source. |
| 5 | Analyzer kaynak | Tarama başında DB `current`; yoksa jar + log (`jar-fallback`). |
| 6 | Draft | Taramaya girmez. Yalnız `current`. |
| 7 | PMD XML | Phase 1 dışı (“ne bulunur” değişmez). |
| 8 | Faktör etiketleri | Phase 1 sonra katalogdan; şimdilik sabit label kabul. |

---

## 1. Karar özeti

1. **Kaynak gerçek:** DB’de tek versioned tablo + `config_json` (YAML ile aynı sözleşme).
2. **Skor üretimi:** Yalnız analyzer. UI/DB canlı skor üretmez.
3. **Uygula → sonraki tarama:** Uygula formülü değiştirir; skorlar bir sonraki analyzer taramasında görünür.
4. **Analyzer:** Classpath YAML yerine (öncelik) DB `current`; jar fallback.
5. **PMD XML:** Phase 1 dokunulmaz (pricing önce).
6. **Normalize rule/globals tabloları:** Yok.
7. **`method_risk_analyze.catalog_version` kolonu:** Yok (DDL yok).

---

## 2. Bugünkü durum

### 2.1 Analyzer

- Detection: `pmd-ruleset-complexity.xml`
- Scoring: classpath `health-score-catalog.yaml` → `HealthScoreCatalog.loadDefault()`
- Motor: `HealthScoreEngine`
- Çıktı: `env.method_risk_analyze` (`risk_score`, `quality_score`, `risk_inputs_json`, `quality_inputs_json`)
- Cache: `IncrementalStateSupport.CACHE_SCHEMA_VERSION` (formül değişince bugün full remeasure)

### 2.2 Inventory

- Backend skor üretmez; sonucu okur.
- Katalog sağlığı / pastalar / faktör filtresi bu satırlara dayanır.
- Faktör etiketleri UI’da sabit liste.

### 2.3 Neden jar YAML’ını UI’dan yazmamalıyız

- Deploy artifact’ına yazmak
- Audit / rollback yok
- Ortamlar sapar
- Cache eski formülü tutabilir

---

## 3. Hedef mimari — tek tablo

### 3.1 `env.health_score_catalog_version` (ad netleşebilir)

| Kolon | Tip (öneri) | Anlam |
|-------|-------------|--------|
| `id` | bigserial PK | Sürüm kimliği |
| `version` | text NOT NULL | örn. `health-v1.3` |
| `status` | text NOT NULL | `current` \| `retired` |
| `config_json` | jsonb NOT NULL | Tam snapshot — **kaynak gerçek** |
| `yaml_text` | text NULL | İsteğe bağlı export |
| `checksum` | text NOT NULL | `config_json` hash |
| `notes` | text NULL | Uygulama notu |
| `applied_at` | timestamptz NOT NULL | Current olduğu an; **immutable** |
| `create_date` / `create_user` / `update_*` | audit | Mevcut env kalıbı |

Kısıtlar:

- `CHECK (status IN ('current','retired'))`
- Partial unique: `UNIQUE (status) WHERE status = 'current'`
- İndeks: `(applied_at DESC)`
- Satır **silinmez**; yalnız `retired`

**`config_json` örneği:**

```json
{
  "version": "health-v1.3",
  "priority_weights": { "critical": 10, "high": 6, "medium": 3, "low": 1 },
  "aggregation": { "w1": 50, "w2": 50, "drill_worst_classes": 3, "drill_worst_methods": 5 },
  "bands": { "quality": {}, "complexity_reported": {} },
  "rules": [
    {
      "id": "CyclomaticComplexity",
      "concept": "branching",
      "axis": "complexity",
      "scope": "method",
      "priority": "critical",
      "weight": 14,
      "kind": "metric",
      "signal": "cyclomaticComplexity",
      "metric_max": 40,
      "overflow_max": 200,
      "aliases": ["CyclomaticComplexMethod"],
      "skip_on_record": false,
      "penalty": null,
      "scale": null,
      "enabled": true
    }
  ]
}
```

İlk seed: jar `health-score-catalog.yaml` → `current`.

### 3.2 Önyüz ↔ snapshot ↔ analyzer

| Alan | UI | Snapshot | Analyzer |
|------|-----|----------|----------|
| `weight`, `metric_max`, `overflow_max`, `penalty` | düzenler | evet | evet |
| `enabled` | switch | evet | **evet** — `enabled != false` skora girer (§0) |
| `priority` | gösterim | evet | weight yoksa `priority_weights` |
| `priority_weights` | gizli | **zorunlu** | evet |
| `bands` | Phase 1 kilit/uyarı | evet | Phase 1 Inventory sabitse skor pastasını değiştirmez; bağlanınca açılır |
| `aggregation` | UI yok | **zorunlu** | evet |
| `aliases`, `signal`, `concept`, `scope`, `kind`, `scale`, `skip_on_record` | UI yok | **kaybolmamalı** | evet |

### 3.3 Tarama↔config bağı (DDL yok)

`method_risk_analyze` / `scan_run` üzerine catalog kolonu **eklenmez**.

| Senaryo | Çözüm |
|---------|--------|
| Aynı günde çok Uygula | `applied_at` timestamp; `applied_at <= T` → max |
| Tarama ortasında Uygula | Analyzer **tarama başında** current pin; çalışan tarama değişmez. Lookup = **scan start** |
| Saat / bitiş kayması | UTC (veya tek TZ); `finished_at` kullanılmaz |
| Silme / `applied_at` düzeltme | Yasak; yanlışlık → yeni Uygula |
| Jar fallback | Log; config satırı yoksa kaynak = jar |

Kanonik lookup:

```text
T = exception_scan_run started_at (metot → scan_run_id)
config = applied_at <= T order by applied_at desc, id desc limit 1
yoksa → jar-fallback
```

**Önerilen (DDL yok):** `risk_inputs_json` içine:

```json
"catalogVersion": "health-v1.3",
"catalogChecksum": "…",
"catalogSource": "db-current" | "jar-fallback"
```

### 3.4 Uygula sözleşmesi

1. `current` oku → `config_json` tam kopya  
2. UI override (weight/tavan/ceza/enabled…)  
3. Gizli alanlar aynen  
4. checksum; insert `current` + `applied_at=now()`  
5. Eski → `retired` (transaction / partial unique güvenli sıra)

### 3.5 Analyzer (zorunlu — bu repo)

1. Tarama başı: DB `current` → `config_json`/`yaml_text` → `HealthScoreCatalog.parse`  
2. Yoksa jar + uyarı  
3. Pin bitene kadar  
4. `enabled: false` skordan çıkar  
5. `risk_inputs_json` iz alanları (önerilir)  
6. Draft okunmaz; jar overwrite yok  

Okuma yolu tercihi: doğrudan DB (scanner zaten inventory DB kullanıyorsa) veya path/API; Phase 1’de hangisi seçilirse dokümante edilir. Classpath yalnız fallback.

XML Phase 1 dışı.

### 3.6 Inventory Backend API (taslak)

- `GET .../current` — güncel snapshot  
- `GET .../versions` — geçmiş (`retired` + current)  
- `GET .../versions/:id` — salt okunur detay  
- `POST .../apply` — Uygula (yeni current)  
- `POST .../import-yaml` — seed (admin)  

Yetki: role-gate, 403.

### 3.7 Sonuçlar nerede görünür?

Uygula katalog sağlığını **hemen** bozmaz. Sonraki analyzer taraması sonrası:

- Servis / metot karmaşıklık–kalite  
- Pastalar, listeler, faktör sayıları (bantlar bağlanınca)  
- Risk karışımı karmaşıklık bileşeni  

Eski taramalar kendi zamanındaki config ile yorumlanır (§3.3).

---

## 4. Konfigürasyon ekranı

### Ürün kuralı

Göz önünde değil; herkes görmez. Masthead butonu / Katalog Sağlığı sekmesi yok. Yetkisiz: menü yok + API 403.

### Yer (kilitli)

```text
Seçenekler (sidebar altı)
  └─ Analiz Konfigürasyonu   ← yalnız yetkili role
        ├─ Güncel sürüm (düzenle + Uygula)
        └─ Geçmiş sürümler (salt okunur)
```

### Ekran

1. Güncel: weight / metric_max / overflow_max / penalty / enabled  
2. Bantlar: Phase 1 kilit veya “Inventory’ye yansımaz” uyarısı  
3. Uygula → “sonraki taramada geçerli”  
4. Geçmiş: `applied_at` listesi, salt okunur  

---

## 5. Etki modeli

| Adım | Ne olur |
|------|---------|
| Düzenle (Uygula öncesi) | DB değişmez |
| Uygula | Yeni `current`; skorlar eski |
| Analyzer tarar | Yeni formülle `method_risk_analyze` |
| Inventory okur | Listeler güncellenir |

Değişmeyen (Phase 1): PMD detection; eski tarama puanları.

---

## 6. Fazlar

### Phase 0 — Kapılar + seed

- Tek tablo DDL + YAML → `current`  
- §0 onayı  

### Phase 1 — Konfig zinciri

1. Backend: tablo + Uygula API + 403  
2. Analyzer: DB current, pin, enabled, jar fallback, JSON iz  
3. UI: Analiz Konfigürasyonu; bant kilidi  

Sıra: Backend → Analyzer → UI.

### Phase 2 — Operasyon

- Geçmiş / “son tarama bu current mi?”  
- (İsteğe) tarama tetikleme  

### Phase 3 — Measurement + rescore

Ölçüm bir kez; formül değişince yalnız skor (PMD’siz), şartlar:

- `measurement_schema` vs `score_schema` (catalog checksum) ayrımı  
- `risk_inputs_json` içinde signals + **hits** (+ `elseIfChain`, omitted, excluded)  
- Eksik pakette full ölçüm; sessiz tahmin yok  
- Bugünkü quality özet adetleri rescore için yetmez  

### Phase 4 — Bantlar, etiketler, PMD XML

- Inventory `config_json.bands`  
- Faktör label katalogdan  
- XML ayrı yetki  

---

## 7. Checklist

### Analyzer

- [ ] DB `current` + pin  
- [ ] Jar fallback + log  
- [ ] `enabled: false` skordan çıkar  
- [ ] `risk_inputs_json` catalog iz (DDL yok)  
- [ ] (Phase 3) measurement + rescore  
- [ ] Test: aynı metrik, farklı weight → beklenen skor  

### Inventory Backend

- [ ] Tek tablo + partial unique `current`  
- [ ] Seed + Uygula (tam snapshot, immutable `applied_at`)  
- [ ] API 403  

### Inventory UI

- [x] Gizli giriş Seçenekler → Analiz Konfigürasyonu + role-gate (mock; API sonra)  
- [ ] Weight/tavan/ceza/enabled; bands Phase 1 kilit  
- [ ] “Sonraki taramada geçerli”  

### Bilinçli dışarıda

- Başka tabloya catalog kolonu  
- Inventory’de ikinci skor motoru  
- Jar YAML overwrite  
- Draft’ı taramaya vermek  
- Phase 1 PMD XML  
- Hit’siz “yaklaşık kalite rescore”u doğru saymak  

---

## 8. Tek cümlelik özet

**Tek versioned tablo + tam `config_json`; Uygula → sonraki tarama. Başka tabloya kolon yok; geçmiş = scan start + immutable `applied_at` (+ JSON iz). Analyzer DB `current` okur. Kapılar kapanmadan kod yok. Rescore hızı Phase 3 measurement ile gelir.**
