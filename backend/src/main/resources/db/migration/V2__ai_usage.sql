-- Requests sent to each AI provider per day (the free tiers are counted per day, so this shows what is left).
CREATE TABLE ai_usage (
    usage_date DATE NOT NULL,
    provider   VARCHAR(20) NOT NULL,
    calls      INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (usage_date, provider)
);
