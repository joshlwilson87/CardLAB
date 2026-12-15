CREATE TABLE records (
  key TEXT PRIMARY KEY,
  value TEXT NOT NULL,
  expires_at INTEGER
);

CREATE INDEX records_expiry ON records(expires_at) WHERE expires_at IS NOT NULL;

CREATE TABLE owner_leases (
  owner TEXT PRIMARY KEY,
  holder TEXT NOT NULL,
  expires_at INTEGER NOT NULL
);

CREATE INDEX owner_leases_expiry ON owner_leases(expires_at);
