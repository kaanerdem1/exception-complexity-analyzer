# System-Inventory-UI — agent notları (code analyzer config + rescore)

Bu dosya **System-Inventory-UI** (ve UI’ya bağlı Backend sözleşmesi) için. Analyzer tarafı tek kaynak: `docs/code-analyzer-config-handoff.md`.  
**Jar modeli (güncel):** `env.code_analyzer_config` — global = `artifact_id IS NULL`, jar = **ayrı satır** (`artifact_id = env.artifact.id`). `config_json.artifact_overrides` **kullanılmıyor**.

---

## UI’nin bilmesi gereken ürün özeti

1. **Tespit (PMD)** kod değişince veya yeni kural/ruleset gerektiğinde — uzun süren iş.
2. **Puanlama (config)** — **Uygula** sonrası ürün yolu: **yeniden tam analiz** (git/repo + PMD + skor). Exception taramasının peşinde karmaşıklık zaten aynı JAR’da çalışıyor; ayrı “sadece rescore” modu **varsayılan değil** (config sık değişir, modüler iki servis yok).
3. Apply bitince yeni bir **`scan_run_id`** oluşur; UI sonuçları bu run’a geçer. Kullanıcıya *“Analiz yenileniyor (kod taranıyor)”* benzeri durum doğru ve beklenen.

---

## Ekran kapsamı (Phase A — şimdi)

| Öğe | Not |
|-----|-----|
| Giriş | `Seçenekler → Analiz Konfigürasyonu` (+ **role-gate**: kim Apply yapabilir?) |
| İçerik | Global parametreler: `rules[]` (id, weight, enabled, metricMax, …), `priority_weights`, `aggregation` |
| `bands` | Config snapshot’ta kalabilir; **skor motoru şimdilik sabit eşik** kullanıyor. UI’da bantları düzenlemek “rapor etiketi / gelecek” ise küçük bilgi metni: *“Skor bantları şu an sistem sabitleriyle uyumlu; bant alanları yalnız kayıt için.”* |
| Jar override | **Phase B** — ayrı UI (artifact seç → sapma → ayrı `code_analyzer_config` satırı). Phase A’da global yeter. |
| Similarity / duplicate | Bu ekranın kapsamı **değil** (CPD ayrı pipeline). Menü metninde “kod kalitesi skoru / karmaşıklık config” gibi net ayır. |

---

## Uygula (Apply) — UI davranışı

### Normal akış (Uygula — tüm config değişiklikleri)

**Kilitli ürün kararı (2026-12-16, sadeleştirme):**

1. Kullanıcı **Uygula** → Backend `POST /api/code-analyzer-config/apply` → yeni aktif `config_id`.
2. Backend başarılıysa **mevcut exception/karmaşıklık tarama** job’unu kuyruğa alır (analyzer JAR, `complexity.enabled=true`, aynı repo listesi / zamanlayıcı mantığı).
3. UI:
   - *“Ayarlar kaydedildi; kod analizi başlatıldı…”* (veya sırada: *“Analiz kuyrukta”*).
   - Mevcut **scan_run** durum bileşenini yeniden kullan (running / done / failed).
   - Bittiğinde sonuç sayfaları **yeni `scan_run_id`** ile refetch.

**Pricing-only vs yeni kural:** UI ayrımı zorunlu değil; ikisi de tam tarama. İsteğe yeni kuralda ek bilgi: *“Yeni kural eklendi; ölçüm tam tarama ile alınacak.”*

### Eksik ölçüm / eski satırlar

Tam tarama sonrası `rescoreMeasurement` dolu satırlar yazılır. Eski run’lar arşivde kalır; UI **son run** gösterir.

### Artifact / jar eşleşmedi

Backend veya job özeti: `unmatchedArtifactClasses: N` (global config ile puanlanan sınıflar).

UI (Phase B’de jar override varken önemli): *“N sınıf için jar ayarı uygulanamadı (env eşleşmesi yok); global parametre kullanıldı.”*

---

## Gösterim — skor ve config tutarlılığı

| Alan | UI notu |
|------|---------|
| `config_id` | Opsiyonel: metot detay / tarama özeti — *“Hesap: config #123”*. Rescore sonrası skor ile birlikte güncellenmeli. |
| `artifact_id` (camr) | Jar override Phase B; detayda “hangi jar config’i” gösterimi. |
| Config değişti, tarama sürüyor | Eski `scan_run` veya “güncelleniyor” banner |
| Tarama bitti | Yeni `scan_run` + `config_id` ile refetch |

**Yapılmayacak:** UI içinde skor hesaplama, yaml/catalog parse, ikinci `HealthScoreEngine`. Tüm skorlar DB’den (analyzer yazdığı `camr`).

---

## İhlal satırları (JSON) — analyzer `f414777+`

Tarama sonrası `env.method_risk_analyze` / `camr` (hangi tablo kullanılıyorsa) içinde:

**`risk_inputs_json.violationFlags`** (nesne):

- `complexity`: dizi — karmaşıklık eksenindeki PMD violation kuralları
- `quality`: dizi — kalite eksenindeki PMD violation kuralları

Her öğe (örnek):

```json
{
  "ruleId": "EmptyCatchBlock",
  "ruleName": "EmptyCatchBlock",
  "beginLine": 42,
  "endLine": 44,
  "lowWeight": false
}
```

`beginLine` / `endLine` yoksa veya `0` ise UI satır göstermez (sentetik EmptyCatch filler).

**`quality_inputs_json.flags`**: `violationFlags.quality` ile aynı dizi (metot kalite detay ekranı için).

**`rescoreMeasurement.hits[]`** (varsa): `ruleName`, `lowWeight`, isteğe `beginLine`, `endLine`; `measurementSchema` yeni taramalarda `2`.

UI: metot detayda ihlal listesinde kural adı + **satır**; dosyaya deep-link için `file_path` + `beginLine` yeterli.

---

## Apply öncesi UX (öneri)

- **Kaydedilmemiş değişiklik** uyarısı (sayfadan çıkış).
- **Diff özeti** (isteğe): “3 kural ağırlığı, 1 kural kapatıldı” — backend diff veya client snapshot karşılaştırması.
- Uygula onayı: *“Son görüntülenen tarama sonuçları yeni ayarlarla yeniden puanlanacak (kod tekrar taranmayacak).”* — yalnız pricing-only path’te.

---

## Backend’in UI için sağlaması gerekenler (UI agent API beklentisi)

Backend agent’a ilet; UI bu sözleşmeyi varsayar.

| Endpoint / olay | UI ihtiyacı |
|-----------------|-------------|
| `GET /api/code-analyzer-config/active` | Form doldurma |
| `GET /api/code-analyzer-config/history` | İsteğe geçmiş / audit |
| `POST /api/code-analyzer-config/apply` | Response: `{ configId, scanJobId? }` — ardından **standart tarama** API’si |
| Tarama durumu | Mevcut exception/complexity scan status (yeni `scan_run_id` when started) |
| 403 | Yetkisiz Apply — role-gate mesajı |

Analyzer endpoint’lerini UI **çağırmaz**; yalnız Backend.

---

## Phase B — Jar override UI (sonra)

- Artifact seçici (`env.artifact`).
- Sapma listesi → Apply = **yeni satır** `code_analyzer_config` (`artifact_id` dolu), global satırı değiştirmez.
- Aynı rescore kuralları; uyarı metinleri jar eşleşmesi için yukarıdaki gibi.
- `health-score-config.md` içindeki eski `artifact_overrides` anlatımını **okuma** — model handoff’taki gibidir.

---

## Test checklist (UI QA)

- [ ] Weight değiştir → Uygula → tarama kuyruğu / running → bitti → yeni skor.
- [ ] Yeni rule id → Uygula → yine tarama (isteğe bilgi metni).
- [ ] Yetkisiz kullanıcı Apply → 403 mesajı.
- [ ] `bands` düzenle → skor bandı etiketleri hâlâ sabit (bilgi metni var).
- [ ] Sonuç sayfası refetch sonrası `config_id` ile skor uyumlu (manuel DB veya API).

---

## Analyzer ile sıra

1. Analyzer: tarama sırasında DB config + measurement (mevcut).
2. Backend: Apply → **tam tarama** tetik (A2).
3. **UI: Apply + scan durumu (A3).**
4. E2E: weight/jar değiştir → Uygula → tarama bitsin → yeni skor + `config_id`.

Sorular: analyzer repo `docs/code-analyzer-config-handoff.md` §Soru–cevap (A1–E19).