-- Analiz konfigürasyonu sürümleri (karmaşıklık / kalite skor kataloğu).
-- Kaynak: docs/health-score-config.md
-- Phase 1: tek tablo. Uygula = yeni current; eski current → retired.

-- Tek kaynak: config_json (jsonb). Analyzer YAML dosyası Uygula anında buradan üretilir;
-- DB’de ayrı yaml_text tutulmaz (çift kayıt yok).

CREATE TABLE IF NOT EXISTS env.health_score_catalog_version (
    id              bigserial PRIMARY KEY,
    version         text NOT NULL,
    status          text NOT NULL,
    config_json     jsonb NOT NULL,
    checksum        text NOT NULL,
    notes           text,
    applied_at      timestamptz NOT NULL DEFAULT now(),
    create_date     timestamptz NOT NULL DEFAULT now(),
    create_user     varchar(64) NOT NULL DEFAULT 'MIGRATION',
    update_date     timestamptz,
    update_user     varchar(64),
    CONSTRAINT health_score_catalog_version_status_check
        CHECK (status = ANY (ARRAY['current'::text, 'retired'::text]))
);

COMMENT ON TABLE env.health_score_catalog_version IS
    'Analiz konfigürasyonu sürümleri. current = uygulanan formül; retired = geçmiş (salt okunur).';

COMMENT ON COLUMN env.health_score_catalog_version.id IS
    'Sürüm PK. method_risk / scan_run bağında catalog_version_id.';

COMMENT ON COLUMN env.health_score_catalog_version.version IS
    'İnsan okunur etiket (YAML version alanı, örn. health-v1.3).';

COMMENT ON COLUMN env.health_score_catalog_version.status IS
    'current | retired. Aynı anda en fazla bir current (partial unique).';

COMMENT ON COLUMN env.health_score_catalog_version.config_json IS
    'Tek kaynak snapshot (jsonb): priority_weights, aggregation, bands, rules[]. Uygula’da YAML dosyasına serialize edilir; analyzer o dosyayı okur.';

COMMENT ON COLUMN env.health_score_catalog_version.checksum IS
    'config_json parmak izi. Tarama kaydına yazılır (hangi içerikle tarandı).';

COMMENT ON COLUMN env.health_score_catalog_version.notes IS
    'Uygula notu (opsiyonel).';

COMMENT ON COLUMN env.health_score_catalog_version.applied_at IS
    'Uygulandığı an. Immutable; UI geçmiş listesi bu kolona göre sıralar.';

COMMENT ON COLUMN env.health_score_catalog_version.create_date IS
    'Satırın DB’ye yazıldığı an (audit).';

COMMENT ON COLUMN env.health_score_catalog_version.create_user IS
    'Yazan kimlik: SSO personId veya sistem. Default: MIGRATION.';

COMMENT ON COLUMN env.health_score_catalog_version.update_date IS
    'Son güncelleme (örn. current → retired). applied_at değiştirilmez.';

COMMENT ON COLUMN env.health_score_catalog_version.update_user IS
    'Son güncelleyen kimlik.';

-- En fazla bir güncel sürüm
CREATE UNIQUE INDEX IF NOT EXISTS ux_health_score_catalog_one_current
    ON env.health_score_catalog_version (status)
    WHERE (status = 'current');

CREATE INDEX IF NOT EXISTS ix_health_score_catalog_applied_at
    ON env.health_score_catalog_version (applied_at DESC);

CREATE INDEX IF NOT EXISTS ix_health_score_catalog_version_label
    ON env.health_score_catalog_version (version);


-- ---------------------------------------------------------------------------
-- Bağlar (ALTER) — mevcut skor / tarama tabloları
-- ---------------------------------------------------------------------------
-- Tercih: tarama düzeyinde bağ (bir tarama = bir formül).
-- method_risk_analyze zaten scan_run_id ile exception_scan_run’a bağlı;
-- formül bilgisini scan_run’a yazmak satır başına tekrar etmez.

ALTER TABLE env.exception_scan_run
    ADD COLUMN IF NOT EXISTS catalog_version_id bigint;

ALTER TABLE env.exception_scan_run
    ADD COLUMN IF NOT EXISTS catalog_checksum text;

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

COMMENT ON COLUMN env.exception_scan_run.catalog_checksum IS
    'Tarama anındaki katalog parmak izi (denormalize; sürüm satırı retired olsa bile iz kalır).';


-- İsteğe bağlı denormalize: metod satırında da version id (rapor / ad-hoc SQL kolaylığı).
-- FK zorunlu değil; scan_run üzerinden join yeterli. Phase 1’de açılabilir.

ALTER TABLE env.method_risk_analyze
    ADD COLUMN IF NOT EXISTS catalog_version_id bigint;

ALTER TABLE env.method_risk_analyze
    ADD COLUMN IF NOT EXISTS catalog_checksum text;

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

COMMENT ON COLUMN env.method_risk_analyze.catalog_checksum IS
    'Skoru üreten katalog parmak izi (denormalize).';
