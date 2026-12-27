CREATE TABLE submitters (
  submitter_id TEXT PRIMARY KEY,
  token_hash TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  last_seen_at INTEGER NOT NULL
);
CREATE TABLE feedback_items (
  id TEXT PRIMARY KEY,
  submitter_id TEXT NOT NULL REFERENCES submitters,
  client_submission_id TEXT NOT NULL,
  category TEXT NOT NULL CHECK(category IN ('bug','suggestion','other')),
  title TEXT NOT NULL,
  description TEXT NOT NULL,
  device_info_json TEXT,
  status TEXT NOT NULL DEFAULT 'open' CHECK(status IN ('open','replied','closed')),
  github_issue_number INTEGER UNIQUE,
  github_issue_url TEXT,
  is_spam INTEGER NOT NULL DEFAULT 0 CHECK(is_spam IN (0,1)),
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  last_event_at INTEGER NOT NULL,
  UNIQUE(submitter_id,client_submission_id)
);
CREATE INDEX feedback_sync ON feedback_items(submitter_id,updated_at);
CREATE INDEX feedback_watermark ON feedback_items(updated_at);
CREATE TABLE feedback_attachments (
  id TEXT PRIMARY KEY,
  submitter_id TEXT NOT NULL REFERENCES submitters,
  client_attachment_id TEXT NOT NULL,
  feedback_id TEXT REFERENCES feedback_items,
  content_type TEXT NOT NULL CHECK(content_type IN ('image/jpeg','image/png')),
  byte_size INTEGER NOT NULL,
  storage_mode TEXT NOT NULL CHECK(storage_mode IN ('r2','d1')),
  r2_key TEXT,
  data_base64 TEXT,
  access_token_hash TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  UNIQUE(submitter_id,client_attachment_id)
);
CREATE INDEX attachment_parent ON feedback_attachments(feedback_id);
CREATE TABLE feedback_comments (
  id TEXT PRIMARY KEY,
  feedback_id TEXT NOT NULL REFERENCES feedback_items,
  author_role TEXT NOT NULL CHECK(author_role IN ('submitter','maintainer')),
  author_label TEXT NOT NULL,
  body TEXT NOT NULL,
  client_comment_id TEXT,
  github_comment_id INTEGER UNIQUE,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  deleted INTEGER NOT NULL DEFAULT 0,
  UNIQUE(feedback_id,client_comment_id)
);
CREATE INDEX comment_parent ON feedback_comments(feedback_id,created_at);
CREATE TABLE push_tokens (
  submitter_id TEXT NOT NULL REFERENCES submitters,
  platform TEXT NOT NULL CHECK(platform IN ('ios','android')),
  token TEXT NOT NULL,
  updated_at INTEGER NOT NULL,
  PRIMARY KEY(submitter_id,platform)
);
CREATE TABLE rate_limits (bucket_key TEXT PRIMARY KEY, window_start INTEGER NOT NULL, count INTEGER NOT NULL);
-- Reserve the idempotency key before calling GitHub. Never blindly replay an ambiguous POST.
CREATE TABLE deliveries (
  delivery_key TEXT PRIMARY KEY, marker TEXT NOT NULL UNIQUE, started_at INTEGER NOT NULL
);
