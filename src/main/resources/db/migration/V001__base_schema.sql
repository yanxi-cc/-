CREATE TABLE app_user (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(50) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    display_name VARCHAR(50) NOT NULL,
    role VARCHAR(20) NOT NULL CHECK (role IN ('USER', 'MERCHANT'))
);

CREATE TABLE shop (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    merchant_id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    category VARCHAR(30) NOT NULL,
    address VARCHAR(150) NOT NULL,
    business_hours VARCHAR(80) NOT NULL,
    description VARCHAR(500) NOT NULL,
    FOREIGN KEY (merchant_id) REFERENCES app_user(id)
);

CREATE TABLE voucher (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    shop_id BIGINT NOT NULL,
    title VARCHAR(80) NOT NULL,
    discount_cents INT NOT NULL CHECK (discount_cents > 0),
    minimum_spend_cents INT NOT NULL,
    stock INT NOT NULL CHECK (stock >= 0),
    starts_at DATETIME(3) NOT NULL,
    ends_at DATETIME(3) NOT NULL,
    CHECK (minimum_spend_cents > discount_cents),
    CHECK (ends_at > starts_at),
    UNIQUE (shop_id, title, starts_at),
    FOREIGN KEY (shop_id) REFERENCES shop(id)
);
