-- Analiz konfigürasyonu sürümleri (karmaşıklık / kalite skor kataloğu).
-- Kaynak: docs/health-score-config.md
-- Phase 1: tek tablo. Uygula = yeni current; eski current → retired.
--
-- Tek kaynak: config_json (jsonb). Ayrı yaml_text yok (çift kayıt yok).
-- Başka tabloya kolon eklenmez (exception_scan_run / method_risk_analyze ALTER yok).
-- Tarama↔config bağı: scan started_at + applied_at lookup; isteğe bağlı iz risk_inputs_json içinde.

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
    'Analiz konfigürasyonu sürümleri. current = uygulanan formül; retired = geçmiş (salt okunur). Satır silinmez.';

COMMENT ON COLUMN env.health_score_catalog_version.id IS
    'Sürüm PK.';

COMMENT ON COLUMN env.health_score_catalog_version.version IS
    'İnsan okunur etiket (YAML version alanı, örn. health-v1.3).';

COMMENT ON COLUMN env.health_score_catalog_version.status IS
    'current | retired. Aynı anda en fazla bir current (partial unique).';

COMMENT ON COLUMN env.health_score_catalog_version.config_json IS
    'Tek kaynak snapshot (jsonb): priority_weights, aggregation, bands, rules[]. Analyzer DB current okur; jar yalnız fallback.';

COMMENT ON COLUMN env.health_score_catalog_version.checksum IS
    'config_json parmak izi (formül kimliği). Geçmiş eşlemede / risk_inputs_json izinde kullanılır.';

COMMENT ON COLUMN env.health_score_catalog_version.notes IS
    'Uygula notu (opsiyonel).';

COMMENT ON COLUMN env.health_score_catalog_version.applied_at IS
    'Bu satırın current olduğu an. Immutable; UI geçmiş listesi ve scan-start lookup buna göre.';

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
