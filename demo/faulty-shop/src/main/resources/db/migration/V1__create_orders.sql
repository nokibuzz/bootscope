CREATE TABLE products (
    sku         TEXT PRIMARY KEY,
    name        TEXT   NOT NULL,
    price_cents BIGINT NOT NULL
);

CREATE TABLE orders (
    id          BIGSERIAL PRIMARY KEY,
    sku         TEXT        NOT NULL REFERENCES products (sku),
    qty         INT         NOT NULL,
    total_cents BIGINT      NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE order_stats (
    sku    TEXT PRIMARY KEY,
    orders BIGINT NOT NULL DEFAULT 0
);
