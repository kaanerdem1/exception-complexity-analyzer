# Ölçüm cache / skor yeniden hesap — ortak uygulama sözleşmesi

Bu belge **ortak kaynaktır**: katalog konfig (önyüz → tek tablo) + analyzer’ın DB’den beslenmesi + (sonraki faz) ölçüm cache / skor yeniden hesap. İş bu metne göre ilerler; çelişen eski taslaklar buna uyarlanır.

Hedef akış:

```text
Önyüz ağırlık/tavan düzenler
        → Uygula
        → tek tabloda yeni current satır (config_json = tam snapshot)
        → önceki current → retired (salt okunur)
        → analyzer bir sonraki taramada current’ı DB’den okur
        → skorları o formülle yazar
```

“Kesinlikle hiç bozulmaz” vaadi yok. Aşağıdaki kapılar kapanmadan kod yazılmaz; kapılar kapanınca skor zinciri bağlanır.

**Kısıt (karar):** Başka tabloya kolon eklenmez (`method_risk_analyze`, `exception_scan_run`, vb. ALTER yok). Katalog için **tek versioned tablo**. İz / formül bağı mevcut zaman damgaları + config geçmişi (+ isteğe bağlı mevcut `risk_inputs_json` içi alan) ile çözülür.

---

## 0. Kod yazmadan önce kapı listesi

Hepsi netleşmeden / kapanmadan implementasyona geçilmez.

| # | Kapı | Karar (kilitli) |
|---|------|------------------|
| 1 | Uygula | Tam snapshot: UI’da görünmeyen alanlar korunur (`priority_weights`, `aggregation`, `aliases`, `signal`, `concept`, `scope`, `kind`, `scale`, `skip_on_record`, …). Override yalnız düzenlenen alanlar. Yeni satır `current`, eskisi `retired`. |
| 2 | `enabled` | Snapshot’ta `enabled: false` kalır (geçmiş/UI). Analyzer skorda **yalnız `enabled != false` kuralları** kullanır; PMD XML aynı (detection değişmez). Switch etkisiz bırakılmaz. |
| 3 | `bands` | Snapshot’ta durur. Phase 1’de Inventory pasta/eşikler **hâlâ sabitse** UI bant alanları **düzenlenemez** veya “şimdilik skor etiketine yansımaz” diye kilitli + uyarı. Weight/tavan/ceza düzenlenir. Bantlar Inventory’ye bağlanınca açılır. |
| 4 | Tarama↔config bağı | **Başka tabloya kolon yok.** Çözüm: §1.3 zaman + pin kuralları. İsteğe bağlı: mevcut `risk_inputs_json` içine `catalogVersion`/`catalogChecksum` yaz (DDL yok). |
| 5 | Analyzer kaynak | Tarama başında DB `current` okunur; yoksa jar classpath + **net log uyarısı** (`CATALOG_SOURCE=jar-fallback`). |
| 6 | Draft | Yok / taramaya girmez. Yalnız `current` taranır. (UI “kaydetmeden uygula” veya taslak ayrı product kararı; tarayıcı draft okumaz.) |
| 7 | PMD XML | Phase 1 dışı bilinçli (“ne bulunur” değişmez). |
| 8 | Faktör etiketleri | Phase 1 sonra: katalog `concept`/id. Şimdilik sabit label kabul; ağırlık işini bloke etmez. |

---

## 1. Tek tablo — katalog konfig

### 1.1 Şema (yeterli)

Tek tablo, örn. `env.health_score_config` (ad netleşir):

| Kolon | Ne için |
|-------|---------|
| `id` | PK |
| `version` | örn. `health-v1.3` |
| `status` | `current` / `retired` — aynı anda tek `current` (partial unique) |
| `config_json` | Tam katalog snapshot (kurallar + globals) — **kaynak gerçek** |
| `yaml_text` | İsteğe bağlı analyzer export; `config_json` ile aynı içerik |
| `checksum` | İçerik hash; “formül değişti mi?” / cache kimliği |
| `notes` | Uygulama notu |
| `applied_at` | Bu satırın current olduğu an — **bir kez yazılır, sonra değişmez** |
| `create_date` / `create_user` / `update_*` | Mevcut env audit kalıbı |

Normalize `health_score_rule` / `globals` tabloları **yok**. UI `config_json` üzerinden çalışır.

### 1.2 Uygula sözleşmesi

1. Mevcut `current` satırı oku → tam `config_json` kopyala  
2. UI değişikliklerini uygula (ağırlık, tavan, üst tavan, ceza, enabled, …)  
3. Gizli alanları olduğu gibi bırak  
4. `checksum` hesapla; yeni satır insert (`status=current`, `applied_at=now()`)  
5. Eski satır `status=retired` (silinmez)  
6. Transaction: partial unique bozulmasın (önce eski retired, sonra yeni current — veya eşdeğer güvenli sıra)

### 1.3 “Hangi YAML ile skorlandı?” — başka tabloya kolon eklemeden

Tarihe bakmak yeterli **ancak** şu kurallarla. Aksi halde §1.3.1 kırılır.

#### 1.3.1 Kırılan senaryolar ve çözüm

| Senaryo | Çözüm (DDL yok) |
|---------|------------------|
| Aynı günde birden fazla Uygula | `applied_at` **timestamp** (saniye+); lookup `applied_at <= T` olanların **max(applied_at)`** (eşitlikte max `id`) |
| Tarama uzun, ortasında yeni `current` | Analyzer **tarama başında** bir kez `current` okur, bellekte pin’ler; bitene kadar o snapshot. Ortadaki Uygula **çalışan taramayı değiştirmez**. Geçmiş sorgu: metot → `scan_run` **start** zamanı `T` (bitiş değil) |
| Saat dilimi / `applied_at` vs bitiş | Her yerde **UTC** (veya tek TZ) sakla/karşılaştır. Lookup her zaman **scan start**, finished_at değil |
| Config satırı silindi / `applied_at` düzeltildi | **Silme yok** (yalnız retired). `applied_at` **immutable**. Audit ile düzeltme yasak; yanlışlık varsa yeni Uygula |
| Jar fallback sanılıp “o günkü YAML” denmesi | DB `current` yoksa analyzer jar kullanır ve loglar. Geçmiş: o tarama aralığında hiç config satırı yoksa / checksum yoksa kaynak = jar. İsteğe bağlı netlik: `risk_inputs_json` içine `catalogSource`, `catalogVersion`, `catalogChecksum` yaz — **yeni kolon değil**, mevcut JSON |

#### 1.3.2 Geçmiş lookup (kanonik)

```text
T = exception_scan_run.start / started_at   (metot satırının scan_run_id’si)

config = satır where status in (current, retired)
         and applied_at <= T
         order by applied_at desc, id desc
         limit 1

yoksa → o tarama jar-fallback (veya seed öncesi)
```

`method_risk_analyze` / `scan_run` üzerine `catalog_version` kolonu **eklenmez**.

#### 1.3.3 İsteğe bağlı güçlendirme (DDL yok)

Analyzer zaten yazdığı `risk_inputs_json` içine:

```json
"catalogVersion": "health-v1.3",
"catalogChecksum": "…",
"catalogSource": "db-current" | "jar-fallback"
```

Tarih join’e ihtiyaç azalır; şema değişmez. Phase 1’de **önerilir**.

### 1.4 Önyüzden tabloya ne gider?

Evet: ağırlık, tavan, üst tavan, ceza, enabled (ve kararlı diğer override’lar) → Uygula → yeni `current`.

Snapshot’ta UI’da görünmeyen alanlar **korunmalı**; yoksa analyzer bozulur.

---

## 2. Analyzer — DB’den besleme (bu repoda bağlanır)

1. Tarama başı: DB’den `status=current` → `config_json` / `yaml_text` parse (`HealthScoreCatalog.parse`)  
2. Yoksa / hata: jar `health-score-catalog.yaml` + uyarı log  
3. Pin’li katalog tüm repo skorları bitene kadar değişmez  
4. `enabled: false` kurallar skora girmez  
5. İsteğe bağlı: `risk_inputs_json` katalog iz alanları (§1.3.3)  
6. Classpath overwrite yok; draft okunmaz  

XML (`pmd-ruleset-complexity.xml`) Phase 1’de sabit.

---

## 3. Ölçüm cache / skor yeniden hesap (sonraki faz)

Formül (checksum) değişince bugün PMD’nin yeniden koşması uzun sürer. İleride:

| Kimlik | Değişince |
|--------|-----------|
| `measurement_schema` | Full PMD ölçüm |
| `score_schema` (= catalog checksum + motor) | Yalnız `HealthScoreEngine` rescore |

### 3.1 Saklanacak measurement (mevcut `risk_inputs_json` içi; yeni tablo yok)

```json
{
  "measurementSchema": 1,
  "excludedFromHealthScore": false,
  "omittedSignals": [],
  "signals": {
    "cyclomatic": 12,
    "cognitive": 18,
    "npath": 64,
    "ncss": 40,
    "parameters": 3,
    "nesting": 4,
    "elseIfChain": 0
  },
  "hits": [
    { "ruleName": "EmptyCatchBlock", "lowWeight": false }
  ],
  "emptyCatchBlocks": 1,
  "classHits": [],
  "recordType": false,
  "catalogVersion": "health-v1.3",
  "catalogChecksum": "…",
  "catalogSource": "db-current"
}
```

Bugünkü `quality_inputs_json` özet adetleri **rescore için yetmez**; hit listesi şart.

Eksik/uyumsuz pakette: sessiz tahmin yok → o dosya full ölçüm.

### 3.2 Akış

```text
Tarama başı: current katalog pin
Her dosya:
  file_hash aynı ve measurement tam ve measurement_schema uyumlu?
    evet + yalnız score_schema değişti → RESCORE
    hayır → FULL ÖLÇÜM (PMD)
Skor + measurement’ı mevcut kolonlara yaz
```

---

## 4. Etki modeli

| Adım | Ne olur |
|------|---------|
| Önyüz düzenle (Uygula öncesi) | DB değişmez |
| Uygula | Yeni `current`; skorlar henüz eski |
| Sonraki analyzer taraması | Yeni formül; detection aynı |
| Inventory okur | Yeni `method_risk_analyze` puanları |
| Kod aynı + measurement hazır (faz 2) | PMD’siz rescore mümkün |

---

## 5. Fazlar

### Phase 0 — Kapılar + seed

- Tek tablo DDL + ilk `current` (jar YAML import)  
- Kapı listesi (§0) ürün/owner onayı  

### Phase 1 — Konfig zinciri (başlangıç)

1. Inventory Backend: tablo + Uygula API + yetki  
2. **Bu repo (analyzer):** DB `current` oku, pin, `enabled`, jar fallback, `risk_inputs_json` iz alanları  
3. Inventory UI: gizli/yetkili ekran; bant kilidi; “sonraki taramada geçerli”  

Sıra: Backend seed → Analyzer okuma → UI Uygula.

### Phase 2 — Operasyon

- Geçmiş liste (`retired` + `applied_at`)  
- “Son tarama bu current ile mi?” (tarih lookup veya JSON iz)  

### Phase 3 — Measurement + rescore

- Hit/sinyal paketi, şema ayrımı, PMD’siz yeniden skor  

### Phase 4 — Bantlar + etiketler + (isteğe) PMD XML

- Inventory bantları `config_json.bands`  
- Faktör label katalogdan  
- XML ayrı yetki  

---

## 6. Checklist

### Analyzer

- [ ] DB `current` yükleme + pin  
- [ ] Jar fallback + log  
- [ ] `enabled: false` skordan çıkar  
- [ ] `risk_inputs_json`: catalogVersion / checksum / source (DDL yok)  
- [ ] (Phase 3) measurement paketi + rescore path  

### Inventory Backend

- [ ] Tek tablo + partial unique `current`  
- [ ] Seed + Uygula (tam snapshot, immutable `applied_at`, silme yok)  
- [ ] API 403 role-gate  

### Inventory UI

- [ ] Gizli giriş + role-gate  
- [ ] Weight/tavan/ceza/enabled; bands Phase 1 kilit/uyarı  
- [ ] “Sonraki taramada geçerli”; draft taramaya gitmez  

### Bilinçli dışarıda

- [ ] Başka tabloya catalog kolonu  
- [ ] Inventory’de ikinci skor motoru  
- [ ] Jar YAML overwrite  
- [ ] Phase 1 PMD XML konfig  
- [ ] Hit’siz “yaklaşık kalite rescore”u doğru saymak  

---

## 7. Tek cümlelik özet

**Tek versioned tablo + tam `config_json` yeter; başka tabloya kolon yok. Geçmiş = scan start + immutable `applied_at` zinciri (pin + silme yasağı); netlik için iz mevcut JSON’a yazılır. Analyzer DB `current` okur. Kapılar (§0) kapanmadan kod yok; kapanınca Uygula → sonraki tarama zinciri tamamlanır. Rescore hızı Phase 3 measurement ile gelir.**
