ALTER TABLE shop ADD COLUMN cache_version BIGINT NOT NULL DEFAULT 0;

CREATE TABLE shop_cache_outbox (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    shop_id BIGINT NOT NULL,
    shop_version BIGINT NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    next_attempt_at DATETIME(3) NOT NULL,
    UNIQUE (shop_id, shop_version),
    FOREIGN KEY (shop_id) REFERENCES shop(id)
);

CREATE INDEX idx_shop_cache_outbox_due ON shop_cache_outbox (next_attempt_at, id);
