# System-Inventory-UI — agent notları (code analyzer config + rescore)

Bu dosya **System-Inventory-UI** (ve UI’ya bağlı Backend sözleşmesi) için. Analyzer tarafı tek kaynak: `docs/code-analyzer-config-handoff.md`.  
**Jar modeli (güncel):** `env.code_analyzer_config` — global = `artifact_id IS NULL`, jar = **ayrı satır** (`artifact_id = env.artifact.id`). `config_json.artifact_overrides` **kullanılmıyor**.

---

## UI’nin bilmesi gereken ürün özeti

1. **Tespit (PMD)** kod değişince veya yeni kural/ruleset gerektiğinde — uzun süren iş.
2. **Puanlama (config)** ağırlık / aç-kapa / jar override — **Uygula** sonrası hedef: **PMD’siz rescore** (analyzer job). UI kullanıcıya “dosyalar yeniden taranıyor” **dememeli** (pricing-only ise).
3. Ekranda görünen karmaşıklık sonuçları **tek bir `scan_run_id`** (son tarama) ile gelir. Config sonrası skor güncellemesi de **önce bu run** için planlandı; geçmiş run ekranlarda yoksa UI onları güncellemeyi umursamaz.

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

### Normal akış (pricing-only değişiklik)

Önerilen ürün kararı (plan):

1. Kullanıcı **Uygula** → Backend `POST /api/code-analyzer-config/apply`.
2. Backend başarılıysa **rescore job** tetikler (analyzer; UI doğrudan analyzer’a gitmez).
3. UI:
   - Buton: loading / disabled.
   - Durum alanı: *“Skorlar güncelleniyor…”* (PMD / tarama kelimesi yok).
   - Backend’den job durumu poll veya SSE/WebSocket (Backend’in sağlayacağı endpoint):
     - `running` → spinner + isteğe ilerleme (`updated / total / skipped`).
     - `completed` → *“Skorlar güncellendi.”* + isteğe son `config_id`.
     - `completed_with_warnings` → özet banner (aşağıdaki uyarılar).
     - `failed` → hata metni + destek / tekrar dene.

4. **Sonuç listeleri** (repo / metot karmaşıklık): Backend aynı `scan_run_id` verisini yeniden okuyunca skorlar güncellenmiş olmalı; UI cache invalidate veya refetch **son tarama** sorgusu ile.

### Tam tarama gerekir (Apply diff — yeni kural veya detection)

Önerilen: Backend Apply diff’inde **yeni `rules[].id`** (veya ruleset sürümü) varsa rescore **başlatılmasın** veya UI’ya `requiresFullScan: true` dönsün.

UI:

- Kırmızı/turuncu banner: *“Yeni kural eklendi veya ölçüm seti değişti. Skorlar ancak tam kod analizi sonrası güncellenir.”*
- Birincil CTA: **Tam analiz başlat** (mevcut complexity scan akışına yönlendir).
- İkincil: *“Yine de kaydet”* sadece config DB’ye yazıldıysa ve kullanıcı bilinçliyse (config kayıtlı ama skorlar eski — `config_id` uyarısı).

### Eksik ölçüm (eski tarama satırları)

Rescore job sonucu `skippedIncomplete: N` gibi bir alan beklenir.

UI banner: *“N metot bu taramada yeniden puanlanamadı (eski ölçüm formatı). Bu repolar için tam analiz gerekir.”*  
Liste: repo veya metot sayısı; sessiz bırakma **yapılmamalı** (plan kararı).

### Artifact / jar eşleşmedi

Backend veya job özeti: `unmatchedArtifactClasses: N` (global config ile puanlanan sınıflar).

UI (Phase B’de jar override varken önemli): *“N sınıf için jar ayarı uygulanamadı (env eşleşmesi yok); global parametre kullanıldı.”*

---

## Gösterim — skor ve config tutarlılığı

| Alan | UI notu |
|------|---------|
| `config_id` | Opsiyonel: metot detay / tarama özeti — *“Hesap: config #123”*. Rescore sonrası skor ile birlikte güncellenmeli. |
| `artifact_id` (camr) | Jar override Phase B; detayda “hangi jar config’i” gösterimi. |
| Config değişti, rescore bitmedi | Liste eski skor gösterir; banner: *“Yeni ayarlar uygulandı, skorlar güncelleniyor…”* |
| Config değişti, sadece pricing, rescore bitti | Refetch; kullanıcıya ek tarama **önerilmez**. |

**Yapılmayacak:** UI içinde skor hesaplama, yaml/catalog parse, ikinci `HealthScoreEngine`. Tüm skorlar DB’den (analyzer yazdığı `camr`).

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
| `POST /api/code-analyzer-config/apply` | Response: `{ configId, applyType: "pricing_only" \| "requires_full_scan", rescoreJobId? }` |
| Rescore durumu | `GET .../rescore-jobs/{id}` veya scan_run’a bağlı status: `state`, `updated`, `total`, `skippedIncomplete`, `warnings[]` |
| Son tarama kimliği | Complexity sonuç sayfalarının kullandığı **`scan_run_id`** — rescore tetiklerken Backend bunu analyzer’a gönderir (UI ile **aynı sorgu**). |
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

- [ ] Sadece weight değiştir → Uygula → “güncelleniyor” → skorlar değişir, tarama CTA çıkmaz.
- [ ] Mock’ta yeni rule id ekle → banner “tam analiz” + rescore spinner yok.
- [ ] Rescore `skippedIncomplete > 0` → banner + sayı.
- [ ] Yetkisiz kullanıcı Apply → 403 mesajı.
- [ ] `bands` düzenle → skor bandı etiketleri hâlâ sabit (bilgi metni var).
- [ ] Sonuç sayfası refetch sonrası `config_id` ile skor uyumlu (manuel DB veya API).

---

## Analyzer ile sıra

1. Analyzer: measurement + rescore job (Phase A1).
2. Backend: Apply + rescore tetik + status API (A2).
3. **UI: bu dosyadaki Apply/durum/uyarılar (A3).**
4. Ortak E2E: weight → Uygula → UI son tarama skoru değişir.

Sorular: analyzer repo `docs/code-analyzer-config-handoff.md` §Soru–cevap (A1–E19).