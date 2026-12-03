# Ölçüm cache / skor yeniden hesap — doğru uygulama sözleşmesi

Bu belge iki konuyu birlikte kapatır:

1. `health-score-config.md` içindeki **katalog konfig tablolarının** yeterliliği
2. YAML/ağırlık değişince **PMD’yi tekrar koşmadan** skoru doğru yeniden yazmak için gereken eksiksiz tasarım

Hedef cümle: **ölçüm bir kez yapılır ve saklanır; formül (katalog) değişince yalnız skor motoru yeniden çalışır.**  
“Kesinlikle hiç bozulmaz” vaadi verilmez; aşağıdaki sözleşmeye uyulursa ölçümlü tarama ile **aynı girdi → aynı skor** üretilir; sözleşme ihlalinde sistem **full ölçüme düşer**, sessiz yanlış skor yazmaz.

---

## 1. Katalog konfig tabloları — yeterlilik değerlendirmesi

Kaynak tasarım (`health-score-config.md`):

| Tablo | Rol |
|-------|-----|
| `env.health_score_catalog_version` | Sürüm, status, `yaml_text`, checksum, audit |
| `env.health_score_rule` | Normalize kural satırları (UI düzenleme) |
| `env.health_score_globals` | priority_weights, bands, aggregation |

### 1.1 Sonuç: neredeyse yeterli, biraz fazla / biraz eksik

**Yeterli yönler**

- Versioned katalog + draft/publish + audit doğru ürün modeli.
- Analyzer’ın kaynak gerçeği olarak `yaml_text` (veya eşdeğer snapshot) saklanması doğru.
- Normalize `rule` tablosu UI için uygundur (ağırlık / tavan satır satır).
- Globals’ın ayrı tutulması ekranı sadeleştirir.

**Fazla / riskli yön**

Üç tabloda **çift kaynak** riski var:

- UI `health_score_rule` günceller
- Analyzer / export `yaml_text` okur
- Publish anında ikisi senkron değilse tarama yanlış formülle gider

**Eksikler (katalog tarafı)**

Mevcut `HealthScoreCatalog.Rule` alanlarından dokümanda eksik olanlar:

| Alan | Neden gerekli |
|------|----------------|
| `skip_on_record` | Record tiplerinde kural atlanır; UI’da yoksa kaybolur |
| `sort_order` / `rule_ord` | YAML sırası / ekran sırası stabil kalsın |
| `catalog_version` FK + unique `(catalog_version_id, rule_id)` | Aynı sürümde çift satır olmasın |

`enabled` kolonu Phase 1’de tehlikelidir: kuralı kapatmak PMD XML’ini değiştirmez; “bulundu ama skora girmedi” ile “hiç bulunmadı” karışır. Phase 1’de ya **kullanma** ya da “yalnız skor paydasından çıkar, detection aynı” diye net etiketle.

**Ölçüm cache / rescore için bu üç tablo yetmez**

Bunlar yalnız **formülü** tutar. Yeniden skor için her metotta saklı **ölçüm paketi** (sinyaller + hit listesi) gerekir. O paket `method_risk_analyze` (veya eşdeğer measurement store) içindedir; katalog tablolarında değildir.

### 1.2 Önerilen tablo modeli (katalog)

Tercih edilen netlik:

```text
env.health_score_catalog_version   ← kaynak gerçek (yaml_text + checksum + status)
env.health_score_rule              ← UI için türetilmiş; publish’te yaml_text’ten üretilir VEYA
                                     kural tablosundan yaml_text yeniden build edilir
env.health_score_globals           ← sürüm başına 1 satır (veya version satırında jsonb)
```

**Tek yön kuralı (zorunlu):** Publish anında yalnızca bir yol “yazan” olur.

| Strateji | Ne yapılır | Ne zaman |
|----------|------------|----------|
| **A — YAML asıl** (önerilen) | Draft YAML veya UI→YAML build; publish’te `yaml_text` checksum’lanır; rule/globals satırları `yaml_text` parse edilerek **yeniden yazılır** | Analyzer ile birebir uyum öncelikliyse |
| **B — Normalize asıl** | UI rule/globals günceller; publish’te `yaml_text` **normalize tablolardan üretilir** | Form tabanlı UI öncelikliyse |

İkisini aynı anda “elle düzenlenebilir asıl” yapma.

`health_score_globals` ayrı tablo olmak zorunda değil; `catalog_version.globals_json` yeter. Ayrı tablo UI join’ini kolaylaştırır, zorunlu değil — **üç tablo fazla değil**, ama globals JSON kolona alınırsa iki tablo da yeter.

### 1.3 Analyzer sonuç satırına ek

`env.method_risk_analyze` (mevcut) üzerine:

| Kolon / alan | Anlam |
|--------------|--------|
| `catalog_version` veya `catalog_version_id` | Bu skor hangi yayınlı katalogla üretildi |
| `measurement_schema` | Ölçüm paketi şema sürümü (aşağıda) |
| `score_schema` | Skor formülü / motor sürümü (aşağıda) |
| `risk_inputs_json` içindeki **measurement** bloğu | Ham sinyaller + hit’ler (aşağıda) |

Yeni “measurement” tablosu şart değil; mevcut satıra zengin JSON + iki şema alanı yeter. İleride hacim büyürse `env.method_measurement` ayrılabilir — Phase 1 için aşırı.

### 1.4 Kısa karar

| Soru | Cevap |
|------|--------|
| Tablolar fazla mı? | Hayır; 2–3 katalog tablosu makul. Globals JSON’a gömülebilir. |
| Az mı? | Katalog için az değil. Rescore için **ölçüm alanları** eksik — onları catalog tablolarına değil `method_risk_analyze`’e ekle. |
| Daha iyi mi böyle? | Versioned `yaml_text` + UI normalize + tek yön publish **doğru**. Inventory içinde ikinci skor motoru kopyalama. |
| `enabled`? | Phase 1’de kapalı tut veya yalnız “skordan çıkar” anlamı ver. |

---

## 2. Ölçüm cache / skor yeniden hesap — ilkeler

### 2.1 İki ayrı kimlik

Bugün `CACHE_SCHEMA_VERSION` hem ölçüm hem formül için tek anahtar gibi davranıyor; formül değişince dosya hash aynı olsa bile **PMD yeniden koşuyor**. Bunu ayır:

| Kimlik | Ne zaman değişir | Etki |
|--------|------------------|------|
| `measurement_schema` | PMD sürümü, ruleset XML, metrik hesap kodu, hit üretimi, saklanan sinyal seti | Full ölçüm (PMD) |
| `score_schema` | Katalog checksum / version, skor motoru algoritması (`HealthScoreEngine` davranışı) | Yalnız rescore |

`score_schema` önerisi: `catalog.checksum` + motor sabitleri hash’i (veya `HealthScoreEngine` + `CACHE_SCHEMA` skor kısmı).  
`measurement_schema` önerisi: tamsayı sürüm (`MEASUREMENT_SCHEMA = N`) — hit/sinyal şekli değişince artar.

### 2.2 Değişmez sözleşme

Aynı `measurement` + aynı katalog + aynı motor ⇒ **bit-eşit skor** (aynı yuvarlama).

Bunu koruyan test zorunlu:

1. Bir dosyayı full ölç  
2. Measurement’ı sakla  
3. Aynı katalogla rescore et → skorlar birebir  
4. Weight değiştir → rescore skor değişir, measurement aynı kalır  
5. Measurement’tan bir hit sil → sistem rescore reddeder, full ölçüme düşer

### 2.3 Ne hızlanır / ne hızlanmaz

| Senaryo | Beklenen |
|---------|----------|
| Publish: yalnız weight / metric_max / overflow / bands / w1-w2 | Rescore; PMD yok → büyük hız kazanımı |
| Kod değişti (file_hash farklı) | O dosya full ölçüm |
| PMD XML / measurement_schema değişti | Full ölçüm |
| Yeni metrik sinyali eklendi, eski satırda yok | Full ölçüm (veya o dosya dirty) |
| İlk tarama / cache boş | Full ölçüm |

---

## 3. Saklanması gereken ölçüm paketi (eksiksiz)

`HealthScoreEngine.scoreMethod(Signals, List<Hit>, excluded, omittedSignals)` girdileri kalıcı olmalıdır.

### 3.1 Method measurement JSON (örnek şekil)

`risk_inputs_json` içine (veya ayrı kolon `measurement_json`) yazılacak kanonik paket:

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
    { "ruleName": "EmptyCatchBlock", "lowWeight": false },
    { "ruleName": "AvoidDeeplyNestedIfStmts", "lowWeight": false }
  ],
  "emptyCatchBlocks": 1,
  "classHits": [],
  "recordType": false
}
```

### 3.2 Alan sözlüğü

| Alan | Zorunlu | Not |
|------|---------|-----|
| `measurementSchema` | evet | Uyuşmazsa rescore yok |
| `signals.*` | evet | `elseIfChain` bugün DB’de yok; **eklenmeli** |
| `hits[]` | evet | Kalite + violation karmaşıklık için; yalnız critical/high özeti yetmez |
| `hits[].ruleName` | evet | PMD / alias adı; motor `matchesHit` ile eşler |
| `hits[].lowWeight` | evet | sealed / düşük ağırlık yolu |
| `omittedSignals` | evet | Ölçülemeyen metrikler paydadan çıkar |
| `excludedFromHealthScore` | evet | trivial accessor |
| `emptyCatchBlocks` | evet | Hit üretimi ile tutarlı kalsın |
| `classHits` / `recordType` | sınıf skoru için | Dosya/sınıf rollup rescore’ta gerekir |
| `file_hash` | evet (mevcut) | Kod değişmedi mi |
| `method` kimliği | evet | path + class + signature + startLine / java_method_id |

### 3.3 Bugünkü veri neden yetmiyor?

| Mevcut | Rescore için |
|--------|----------------|
| `metrics` (CC, cognitive, npath, ncss, nesting, params) | Kısmen — `elseIfChain` yok |
| `quality_inputs_json` (critical/high/medium/style **adet**) | Yetersiz — kural kuralı hit ve lowWeight yok; weight değişince yeniden dağıtılamaz |
| `riskFactors` metin satırları | Kırılgan; parse edilerek motor girdisi yapılmamalı |
| Skor alanları | Çıktı; girdi değil |

**Sonuç:** Phase 3 “inputs_json ile yaklaşık recompute” ancak **hit listesi yazıldıktan sonra** “yaklaşık” değil **tam** olur. Hit’siz simülasyon bilinçli olarak hatalı kalır.

### 3.4 Sınıf / dosya / proje

Metot rescore yetmez. Aynı pass’te:

1. Metot skorları  
2. Sınıf: metot LOC ağırlıklı ortalama + `classHits`  
3. Dosya / modül / proje özetleri  

Bunlar measurement’dan türetilir; PMD gerekmez.

---

## 4. Tarama akışı (analyzer)

```text
                    ┌─────────────────────────────┐
                    │ Published katalog yükle     │
                    │ (path / API / fallback jar) │
                    └──────────────┬──────────────┘
                                   ▼
                    score_schema = f(catalog, engine)
                    measurement_schema = sabit N
                                   ▼
              Her repo / dosya için:
                                   │
                    file_hash aynı mı?
                         │
            hayır ───────┴─────── evet
              │                     │
              ▼                     ▼
         FULL ÖLÇÜM          önceki satırda
         (PMD+metrik)        measurement_schema
              │              uyumlu + paket tam mı?
              │                     │
              │            hayır ───┴─── evet
              │              │            │
              │              ▼            ▼
              │         FULL ÖLÇÜM    RESCORE
              │         (eksik/kirli) (HealthScoreEngine)
              │              │            │
              └──────────────┴──────┬─────┘
                                    ▼
                     method_risk_analyze yaz
                     (measurement + scores + catalog_version)
                                    ▼
                     score_schema / catalog_version güncelle
```

### 4.1 Rescore kabul koşulları (hepsi true)

1. `file_hash` (veya eşdeğer içerik kimliği) eşleşiyor  
2. Önceki `measurementSchema ==` güncel `MEASUREMENT_SCHEMA`  
3. `signals` zorunlu alanları dolu  
4. `hits` dizisi mevcut (boş dizi geçerli; `null` değil)  
5. `omittedSignals` / `excludedFromHealthScore` mevcut  
6. Sınıf rollup gerekiyorsa `classHits` / `recordType` mevcut  

Herhangi biri false → **o dosya/metot full ölçüm**; sessiz tahmin yok.

### 4.2 Rescore adımları

1. Measurement paketini oku  
2. `HealthScoreEngine.scoreMethod(...)` çağır  
3. `risk_score`, `quality_score`, `risk_inputs_json` skor kısımları, `quality_inputs_json` yeniden yaz  
4. **Measurement bloğunu değiştirme**  
5. `catalog_version` / `score_schema` yeni yayınlı değere yaz  
6. Rollup’ları yeniden hesapla  

### 4.3 Full ölçüm adımları

1. PMD ruleset + JavaMetrics (bugünkü pipeline)  
2. Measurement paketini üret ve yaz  
3. Skoru aynı motorla yaz  
4. Her iki şema alanını yaz  

### 4.4 Catalog publish sonrası

UI publish **skor üretmez**. Sonraki analyzer koşusu:

- Kod aynıysa → rescore path  
- `complexity.cache.enabled` / DB file_hash yolu measurement’ı korur; skor kimliği değişti diye PMD’yi **kırmamalı**

Bugünkü davranış (`hashedScanMatchesScore` false → hash’leri boşalt → yeniden ölç) **değiştirilecek**: skor uyuşmazlığında hash’ler durur, measurement okunur, yalnız skor yenilenir.

---

## 5. Katalog publish ile analyzer köprüsü

`health-score-config.md` ile uyumlu minimum:

1. Analyzer published YAML’ı path veya API’den okur; yoksa classpath default  
2. Her `method_risk_analyze` satırına `catalog_version` (veya id) yazılır  
3. Inventory sonuç ekranları eski taramayı kendi `catalog_version` ile gösterir  
4. UI’da durum şeridi: “Yayınlı sürüm / Son tarama bu sürümle mi?”

Öneri (Phase 1): **dosya/path** (`HEALTH_SCORE_CATALOG_PATH`); API ikinci adım.

---

## 6. UI / Backend — rescore ile ilişkili ekran metinleri

Publish uyarısı (zorunlu metin anlamı):

> Kaydetmek draft’tır. Yayınlamak sonraki analyzer taramasının formülünü değiştirir.  
> Kod değişmediyse tarama **ölçümü tekrarlamadan skorları yeniden hesaplar**.  
> PMD ruleset veya ölçüm şeması değiştiyse tam ölçüm gerekir.

Durum şeridi:

| Gösterge | Anlam |
|----------|--------|
| Yayınlı: `health-v1.3` | `status=published` |
| Son tarama katalog: `health-v1.2` | method_risk’ten max scan |
| Yeniden tarama gerekli | published ≠ son tarama katalog |
| Son tarama modu | `rescore` / `full` / `mixed` (scan meta) |

Phase 3 simülasyon: **aynı measurement paketi** + draft katalog ile analyzer motorunun (veya paylaşılan library’nin) dry-run’ı. Inventory’ye ikinci skor motoru kopyalama — çift kaynak yasağı `health-score-config.md` ile aynı.

---

## 7. DDL / alan ekleri (özet)

### 7.1 Katalog (Inventory)

`health_score_catalog_version` — dokümandaki gibi + zorunlu:

- `yaml_text`, `checksum`, `status`, audit alanları  
- İsteğe bağlı: `globals_json` (ayrı globals tablosu yerine)

`health_score_rule` — dokümandaki kolonlar + :

- `skip_on_record boolean not null default false`  
- `rule_ord int`  
- unique `(catalog_version_id, rule_id)`  
- Phase 1: `enabled` kullanma veya anlamını kilitle

### 7.2 Sonuç (Analyzer yazar)

`method_risk_analyze`:

- `catalog_version text` (veya FK id)  
- `measurement_schema int`  
- `score_schema text` (checksum)  
- `risk_inputs_json` / `measurement_json` içinde §3 paketi  

İsteğe bağlı scan meta (`exception_scan_run` veya job.json):

- `catalog_version`, `rescore_files`, `remeasured_files`, `rescore_rejected_incomplete`

### 7.3 Gerekmeyen tablolar (Phase 1)

- Ayrı `method_measurement` (şimdilik JSON yeter)  
- Ayrı `score_recompute_job` (tarama zaten job)  
- Inventory’de skor sonuç cache tablosu (method_risk yeterli)

---

## 8. Bozulma / kaçırma riskleri ve kapılar

| Risk | Kapı |
|------|------|
| Hit saklanmadan rescore | Kabul koşulu 4 → full ölçüm |
| `elseIfChain` eksik | Kabul koşulu 3 → full ölçüm |
| Eski satırlar (schema yok) | Uyumsuz → full ölçüm; bir kez dolunca sonraki publish’ler ucuz |
| Metot “kaçtı” (yanlış excluded) | Measurement’da flag; full ölçümle aynı kod yolu yazmalı |
| İmputed / ölçülemedi | Skor null kalır; rescore uydurma skor yazmaz |
| Alias / rule_id rename | measurement_schema bump veya hit kanonik id’ye normalize |
| Ruleset XML değişti, YAML aynı | measurement_schema bump → full |
| Çift kaynak yaml vs rule tablosu | Tek yön publish (§1.2) |
| Yuvarlama farkı | Aynı `HealthScoreEngine`; golden test |
| Workers / paralel | Rescore CPU hafif; measurement yazımı atomik satır |

**Metot kaçırmama garantisi:** Rescore, measurement’daki metot kümesini kullanır. Full ölçümdeki metot keşfi (PMD AST) tekrarlanmaz. Bu yüzden:

- Measurement eksik metot içeriyorsa rescore da eksik kalır (kaynak full ölçüm hatası)  
- Measurement doğruysa rescore metot eklemez/silmez; yalnız skor yazar  
- Kod değiştiyse file_hash kırılır → full ölçüm → metot kümesi yenilenir  

Yani “kaçırma” rescore’un değil, **önceki ölçümün veya hash tespitinin** problemidir. Hash false-negative (kod değişti sayılmadı) klasik cache riskidir; mevcut file_hash SHA ile aynı kapı.

---

## 9. Test planı (zorunlu)

1. **Golden parity:** full ölçüm → measurement dump → aynı katalog rescore → skor JSON eşit  
2. **Weight delta:** Cyclomatic weight değiştir → yalnız complexity skorları değişir; signals/hits byte-eşit  
3. **Incomplete reject:** hits=null satır → rescore reddi + o dosya full  
4. **Schema bump:** MEASUREMENT_SCHEMA+1 → tüm dosyalar full  
5. **Publish without code change:** published checksum değişir, file_hash aynı → tarama logunda `rescore`, PMD adımı yok/minimal  
6. **Mixed repo:** bazı dosyalar dirty hash → mixed sayaçlar  
7. **Imputed:** ölçülemedi satır skor null kalır  
8. **Catalog fallback:** path yok → jar default; tarama yine tamamlanır  

---

## 10. Fazlara oturtma

| Faz | İş | Rescore? |
|-----|-----|----------|
| Phase 0 | Katalog seed + salt okunur UI | Hayır |
| Phase 1a | Analyzer published katalog okur + `catalog_version` yazar | Hayır (hâlâ full veya bugünkü cache) |
| **Phase 1b** | Measurement paketi yaz + kimlik ayrımı + rescore path | **Evet — asıl hız kazanımı** |
| Phase 2 | Diff / rollback / “tarama gerekli” rozeti | Meta |
| Phase 3 | Draft ile before/after (aynı measurement) | Simülasyon = rescore dry-run |
| Phase 4 | PMD XML | measurement_schema bump |

`health-score-config.md` açık soru 3 cevabı:  
**Publish sonrası varsayılan = measurement cache + skor yeniden hesap; full rescan yalnız measurement_schema / kod / eksik paket.**

---

## 11. Checklist (uygulama)

### Analyzer (`exception-complexity-analyzer`)

- [ ] `MEASUREMENT_SCHEMA` sabiti; `score_schema` = katalog checksum (+ motor)  
- [ ] `risk_inputs_json` / `measurement_json` kanonik paket (§3)  
- [ ] `elseIfChain`, `hits`, `omittedSignals`, `excluded` yazımı  
- [ ] `hashedScanMatchesScore` yerine: skor farklıysa rescore; measurement uyumsuzsa full  
- [ ] Published katalog `loadFromPath` / env; classpath fallback  
- [ ] `catalog_version` kolonuna yaz  
- [ ] Golden parity + incomplete-reject testleri  
- [ ] Log: `rescore_files`, `remeasured_files`, `rejected_incomplete`

### Inventory Backend

- [ ] Catalog version / rule / globals DDL (§1, §7)  
- [ ] Publish tek yön (yaml↔normalize)  
- [ ] API role-gate  
- [ ] `method_risk_analyze` okurken `catalog_version` göster

### Inventory UI

- [ ] Gizli giriş + role-gate  
- [ ] Draft / publish / “sonraki taramada; kod aynıysa rescore” metni  
- [ ] Durum şeridi: yayınlı vs son tarama katalog

### Bilinçli dışarıda

- [ ] Inventory içinde ikinci skor motoru  
- [ ] Hit’siz “yaklaşık” kalite rescore’unu doğru saymak  
- [ ] Jar içi YAML overwrite  
- [ ] Draft’ı production taramaya sessiz vermek  

---

## 12. Tek cümlelik özet

**Katalog için 2–3 versioned tablo doğru ve yeterli; rescore için asıl eksik, katalog değil — her metoda yazılan tam measurement paketidir. Kimlikleri ayır, paketi eksiksiz sakla, eksikte full ölçüme düş: o zaman hızlanır ve skorlar ölçümlü tarama ile aynı hesaplanır; metot kümesi önceki doğru ölçümle korunur, uydurma tamamlanmaz.**
