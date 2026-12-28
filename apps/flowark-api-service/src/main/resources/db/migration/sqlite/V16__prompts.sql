-- The Prompt library of a product: the prompts people saved, and what they changed about a default one (an empty
-- name or text means the default's). Defaults have no row until somebody changes one.
CREATE TABLE prompts (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    product_id BIGINT NOT NULL,
    prompt_key VARCHAR(80) NOT NULL,
    name VARCHAR(80),
    text TEXT,
    query TEXT,
    query_tool VARCHAR(40),
    previous_query TEXT,
    is_favorite BOOLEAN NOT NULL,
    version BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT uq_prompts UNIQUE (product_id, prompt_key),
    CONSTRAINT fk_prompts_product FOREIGN KEY (product_id) REFERENCES products (id) ON DELETE CASCADE
);
