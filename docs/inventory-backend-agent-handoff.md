# System-Inventory-Backend — agent notları (config Apply → tarama)

Analyzer sözleşmesi: `docs/code-analyzer-config-handoff.md`. UI: `docs/inventory-ui-agent-handoff.md`.

## Operasyonel karar (2026-12-16)

Config **sık değişmez**; sistem exception + karmaşıklığı **aynı analyzer JAR**’da koşturuyor. **Apply sonrası varsayılan:** ayrı PMD’siz rescore **değil**, **yeniden tam tarama** (git/repo + PMD + skor).

`CodeAnalyzerRescore` / `--rescore-scan-run-id` analyzer’da kalır; prod yolu **tarama tetiklemek**.

## Backend yapılacaklar

1. **`POST /api/code-analyzer-config/apply`** — mevcut; yeni aktif satır + `config_id`.
2. **Apply başarılı** → mevcut **scan job** API’nizi çağırın (`complexity.enabled=true`, aynı repo/proje listesi, DB `code_analyzer_config` zaten güncel).
3. **Apply diff (opsiyonel):** yeni `rules[].id` için ek mesaj; davranış yine tam tarama.
4. **İkinci motor yok** — skor hesabı analyzer taramasında; siz yalnızca config tablosu + kuyruk.
5. **Jar override** — ayrı `code_analyzer_config` satırı (`artifact_id`); tarama kapsamı hâlâ repo bazlı; skorda `PmdFileMetricsBuilder` + `artifact_id` seçimi.

## Analyzer tarafında hazır olanlar

- `CodeAnalyzerConfigLoader` + tarama başı `openHealthScoreScanContext()`
- `camr.config_id`, `camr.artifact_id`, `risk_inputs_json.rescoreMeasurement`
- Incremental cache: `config_id` değiştiyse skor reuse yapılmaz

## Tetikleme örneği (sizin orchestration)

Apply → `scanRunId = enqueueExceptionScan({ complexity: true, ... })` → UI mevcut scan status ile izler.

**Gerekmez:** Apply sonrası `--rescore-scan-run-id` (yalnız ops/test).

## E2E

Seed config → Apply → tarama bitsin → `SELECT config_id, risk_score FROM env.code_analyzer_method_result WHERE scan_run_id = ?`.