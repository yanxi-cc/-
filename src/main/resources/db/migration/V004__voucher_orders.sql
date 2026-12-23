CREATE TABLE voucher_order (
    order_id CHAR(36) PRIMARY KEY,
    voucher_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    reserved_at DATETIME(3) NOT NULL,
    created_at DATETIME(3) NOT NULL,
    UNIQUE (voucher_id, user_id),
    FOREIGN KEY (voucher_id) REFERENCES voucher(id),
    FOREIGN KEY (user_id) REFERENCES app_user(id)
);

CREATE TABLE voucher_order_rejection (
    order_id CHAR(36) PRIMARY KEY,
    voucher_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    reserved_at DATETIME(3) NOT NULL,
    reason VARCHAR(32) NOT NULL,
    existing_order_id CHAR(36),
    FOREIGN KEY (voucher_id) REFERENCES voucher(id),
    FOREIGN KEY (user_id) REFERENCES app_user(id)
);
