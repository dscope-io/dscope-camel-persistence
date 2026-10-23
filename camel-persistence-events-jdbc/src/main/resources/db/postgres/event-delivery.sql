-- PostgreSQL event delivery store. Apply explicitly with the DDL account; runtime never runs DDL.
-- No dependency on dealer data. All times are timestamptz; retention is activation + 7 days.
-- Streams are locked before subscriptions/deliveries for activation, subscribe, ack and cancellation.
CREATE TABLE IF NOT EXISTS event_delivery_streams (
    audience text NOT NULL,
    recipient text NOT NULL,
    head bigint NOT NULL DEFAULT 0 CHECK (head >= 0),
    replay_floor bigint NOT NULL DEFAULT 0 CHECK (replay_floor >= 0),
    PRIMARY KEY (audience, recipient)
);
CREATE TABLE IF NOT EXISTS event_delivery_journal (
    intent_key text PRIMARY KEY,
    event_id text NOT NULL,
    name text NOT NULL,
    audience text NOT NULL,
    recipient text NOT NULL,
    data jsonb NOT NULL CHECK (jsonb_typeof(data) = 'object'),
    occurred_at timestamptz NOT NULL,
    staged_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    last_checked_at timestamptz,
    activated_at timestamptz,
    seq bigint,
    UNIQUE (event_id, name, audience, recipient),
    UNIQUE (audience, recipient, seq),
    CHECK ((seq IS NULL) = (activated_at IS NULL)),
    FOREIGN KEY (audience, recipient) REFERENCES event_delivery_streams
);
CREATE INDEX IF NOT EXISTS event_delivery_staged_idx ON event_delivery_journal((coalesce(last_checked_at,staged_at)),staged_at) WHERE seq IS NULL;
CREATE INDEX IF NOT EXISTS event_delivery_replay_idx ON event_delivery_journal(audience, recipient, seq) WHERE seq IS NOT NULL;
CREATE TABLE IF NOT EXISTS event_delivery_subscriptions (
    id text PRIMARY KEY,
    owner_id text NOT NULL,
    audience text NOT NULL,
    recipient text NOT NULL,
    principal jsonb NOT NULL,
    name text NOT NULL,
    args jsonb NOT NULL,
    url text NOT NULL,
    secret text NOT NULL,
    previous_secret text,
    previous_secret_until timestamptz,
    expires_at timestamptz NOT NULL,
    active boolean NOT NULL DEFAULT true,
    ack_seq bigint NOT NULL CHECK (ack_seq >= 0),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (audience, recipient) REFERENCES event_delivery_streams
);
CREATE INDEX IF NOT EXISTS event_delivery_subscription_stream_idx ON event_delivery_subscriptions(audience, recipient) WHERE active;
CREATE TABLE IF NOT EXISTS event_delivery_deliveries (
    id uuid PRIMARY KEY,
    subscription_id text NOT NULL REFERENCES event_delivery_subscriptions ON DELETE CASCADE,
    intent_key text NOT NULL REFERENCES event_delivery_journal ON DELETE CASCADE,
    seq bigint NOT NULL,
    status text NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','leased','sent','failed','cancelled')),
    attempts integer NOT NULL DEFAULT 0,
    lease uuid,
    lease_until timestamptz,
    available_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    http_status integer,
    failure text,
    UNIQUE(subscription_id, intent_key)
);
CREATE INDEX IF NOT EXISTS event_delivery_delivery_claim_idx ON event_delivery_deliveries(available_at, seq) WHERE status IN ('pending','leased');
