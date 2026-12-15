CREATE TABLE IF NOT EXISTS recipe_ratings (
    id BIGSERIAL PRIMARY KEY,
    recipe_id BIGINT NOT NULL REFERENCES trim_recipes(id) ON DELETE CASCADE,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    score INT NOT NULL CHECK (score >= 1 AND score <= 5),
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_recipe_ratings_recipe_user UNIQUE (recipe_id, user_id)
);

CREATE TABLE IF NOT EXISTS recipe_reports (
    id BIGSERIAL PRIMARY KEY,
    recipe_id BIGINT NOT NULL REFERENCES trim_recipes(id) ON DELETE CASCADE,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_recipe_reports_recipe_user UNIQUE (recipe_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_telemetry_events_user_created ON telemetry_events (user_id, created_at);
