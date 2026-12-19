ALTER TABLE platform_document_storage_connections ADD COLUMN aws_config_json TEXT;
ALTER TABLE platform_document_storage_connections DROP CONSTRAINT uq_document_storage_bucket;
CREATE UNIQUE INDEX uq_document_storage_hosted_bucket ON platform_document_storage_connections(bucket)
    WHERE mode = 'LOOMAI_HOSTED_S3';
