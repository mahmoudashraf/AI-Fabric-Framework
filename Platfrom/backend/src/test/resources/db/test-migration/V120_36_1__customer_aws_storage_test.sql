-- H2 schema mirror of V250; the PostgreSQL test verifies the partial unique index.
ALTER TABLE platform_document_storage_connections ADD COLUMN aws_config_json TEXT;
ALTER TABLE platform_document_storage_connections DROP CONSTRAINT uq_document_storage_bucket;
