-- Analiz konfigürasyonu sürümleri (karmaşıklık / kalite skor kataloğu).
-- Kaynak: docs/health-score-config.md
-- Phase 1: tek tablo. Uygula = yeni satır ekle.
-- Güncel sürüm = applied_at DESC LIMIT 1 (status / checksum / notes yok).
-- Tek kaynak: config_json (jsonb). yaml_text yok.

CREATE TABLE IF NOT EXISTS env.health_score_catalog_version (
    id              bigserial PRIMARY KEY,
    version         text NOT NULL,
    config_json     jsonb NOT NULL,
    applied_at      timestamptz NOT NULL DEFAULT now(),
    create_date     timestamptz NOT NULL DEFAULT now(),
    create_user     varchar(64) NOT NULL DEFAULT 'MIGRATION',
    update_date     timestamptz,
    update_user     varchar(64)
);

COMMENT ON TABLE env.health_score_catalog_version IS
    'Analiz konfigürasyonu sürümleri. Her Uygula yeni satır. Güncel = en son applied_at.';

COMMENT ON COLUMN env.health_score_catalog_version.id IS
    'Sürüm PK. scan_run / method_risk bağında catalog_version_id.';

COMMENT ON COLUMN env.health_score_catalog_version.version IS
    'İnsan okunur etiket (YAML version alanı, örn. health-v1.3).';

COMMENT ON COLUMN env.health_score_catalog_version.config_json IS
    'Tek kaynak snapshot (jsonb): priority_weights, aggregation, bands, rules[].';

COMMENT ON COLUMN env.health_score_catalog_version.applied_at IS
    'Uygulandığı an. Immutable. Güncel sürüm ve UI geçmiş listesi bu kolona göre sıralanır.';

COMMENT ON COLUMN env.health_score_catalog_version.create_date IS
    'Satırın DB’ye yazıldığı an (audit).';

COMMENT ON COLUMN env.health_score_catalog_version.create_user IS
    'Yazan kimlik: SSO personId veya sistem. Default: MIGRATION.';

COMMENT ON COLUMN env.health_score_catalog_version.update_date IS
    'Son güncelleme anı (audit; satırlar genelde immutable).';

COMMENT ON COLUMN env.health_score_catalog_version.update_user IS
    'Son güncelleyen kimlik.';

CREATE INDEX IF NOT EXISTS ix_health_score_catalog_applied_at
    ON env.health_score_catalog_version (applied_at DESC);

CREATE INDEX IF NOT EXISTS ix_health_score_catalog_version_label
    ON env.health_score_catalog_version (version);


-- Bağ: bir tarama / skor satırı = bir formül sürümü (yalnız catalog_version_id)
ALTER TABLE env.exception_scan_run
    ADD COLUMN IF NOT EXISTS catalog_version_id bigint;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
          FROM pg_constraint
         WHERE conname = 'fk_exception_scan_run_catalog_version'
    ) THEN
        ALTER TABLE env.exception_scan_run
            ADD CONSTRAINT fk_exception_scan_run_catalog_version
            FOREIGN KEY (catalog_version_id)
            REFERENCES env.health_score_catalog_version (id)
            ON DELETE SET NULL;
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS ix_exception_scan_run_catalog_version
    ON env.exception_scan_run (catalog_version_id)
    WHERE (catalog_version_id IS NOT NULL);

COMMENT ON COLUMN env.exception_scan_run.catalog_version_id IS
    'Bu taramada kullanılan analiz konfigürasyonu (env.health_score_catalog_version.id). Eski taramalar NULL kalabilir.';


ALTER TABLE env.method_risk_analyze
    ADD COLUMN IF NOT EXISTS catalog_version_id bigint;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
          FROM pg_constraint
         WHERE conname = 'fk_method_risk_analyze_catalog_version'
    ) THEN
        ALTER TABLE env.method_risk_analyze
            ADD CONSTRAINT fk_method_risk_analyze_catalog_version
            FOREIGN KEY (catalog_version_id)
            REFERENCES env.health_score_catalog_version (id)
            ON DELETE SET NULL;
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS ix_method_risk_analyze_catalog_version
    ON env.method_risk_analyze (catalog_version_id)
    WHERE (catalog_version_id IS NOT NULL);

COMMENT ON COLUMN env.method_risk_analyze.catalog_version_id IS
    'Skoru üreten konfig sürümü. Genelde scan_run.catalog_version_id ile aynı; denormalize kolaylık.';
