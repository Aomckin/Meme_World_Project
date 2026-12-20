-- Only the offline pilot initializer can provision the single registrar. No member promotion.
CREATE TABLE IF NOT EXISTS world_registrar (
  slot TINYINT PRIMARY KEY,
  username VARCHAR(32) NOT NULL UNIQUE,
  password_hash CHAR(60) CHARACTER SET ascii NOT NULL,
  CHECK (slot=1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- A successful INSERT claims both the handle and a one-use invitation, or neither.
-- Existing public demo identities remain separate; there is no client-selectable role.
CREATE TABLE IF NOT EXISTS world_member (
  username VARCHAR(32) PRIMARY KEY,
  password_hash CHAR(60) CHARACTER SET ascii NOT NULL,
  invite_digest CHAR(64) CHARACTER SET ascii NOT NULL UNIQUE,
  joined_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS asset (
  sha256 CHAR(64) CHARACTER SET ascii PRIMARY KEY,
  object_key CHAR(36) CHARACTER SET ascii NOT NULL UNIQUE,
  mime VARCHAR(32) NOT NULL,
  width INT NOT NULL,
  height INT NOT NULL,
  byte_size INT NOT NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS artifact (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  sha256 CHAR(64) CHARACTER SET ascii NOT NULL UNIQUE,
  title VARCHAR(120) NOT NULL,
  contributor VARCHAR(32) NOT NULL,
  active BOOLEAN NOT NULL DEFAULT TRUE,
  FOREIGN KEY (sha256) REFERENCES asset(sha256)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS collection_entry (
  username VARCHAR(32) NOT NULL,
  artifact_id BIGINT NOT NULL,
  note VARCHAR(500) NOT NULL DEFAULT '',
  PRIMARY KEY (username, artifact_id),
  FOREIGN KEY (artifact_id) REFERENCES artifact(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Old entries have no recorded collection time. Never invent one on upgrade or re-collect.
CREATE TABLE IF NOT EXISTS collection_time (
  username VARCHAR(32) NOT NULL,
  artifact_id BIGINT NOT NULL,
  collected_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (username,artifact_id),
  FOREIGN KEY (username,artifact_id) REFERENCES collection_entry(username,artifact_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS collection_tag (
  username VARCHAR(32) NOT NULL,
  artifact_id BIGINT NOT NULL,
  tag VARCHAR(24) COLLATE utf8mb4_bin NOT NULL,
  PRIMARY KEY (username,artifact_id,tag),
  FOREIGN KEY (username,artifact_id) REFERENCES collection_entry(username,artifact_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS collection_folder (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  username VARCHAR(32) NOT NULL,
  name VARCHAR(40) COLLATE utf8mb4_bin NOT NULL,
  UNIQUE (username,name),
  UNIQUE (username,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS folder_entry (
  username VARCHAR(32) NOT NULL,
  folder_id BIGINT NOT NULL,
  artifact_id BIGINT NOT NULL,
  PRIMARY KEY (username,folder_id,artifact_id),
  FOREIGN KEY (username,folder_id) REFERENCES collection_folder(username,id) ON DELETE CASCADE,
  FOREIGN KEY (username,artifact_id) REFERENCES collection_entry(username,artifact_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS exhibition (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  owner VARCHAR(32) NOT NULL,
  title VARCHAR(80) NOT NULL,
  intro VARCHAR(500) NOT NULL DEFAULT '',
  published BOOLEAN NOT NULL DEFAULT FALSE,
  UNIQUE (owner, id),
  INDEX public_shows(published, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS exhibit (
  exhibition_id BIGINT NOT NULL,
  owner VARCHAR(32) NOT NULL,
  artifact_id BIGINT NOT NULL,
  position_no INT NOT NULL,
  caption VARCHAR(200) NOT NULL DEFAULT '',
  frame ENUM('walnut','ivory','black') NOT NULL,
  PRIMARY KEY (exhibition_id, artifact_id),
  UNIQUE (exhibition_id, position_no),
  FOREIGN KEY (owner, exhibition_id) REFERENCES exhibition(owner, id),
  FOREIGN KEY (owner, artifact_id) REFERENCES collection_entry(username, artifact_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS upload_attempt (
  username VARCHAR(32) NOT NULL,
  request_id CHAR(36) CHARACTER SET ascii NOT NULL,
  object_key CHAR(36) CHARACTER SET ascii NOT NULL UNIQUE,
  sha256 CHAR(64) CHARACTER SET ascii NOT NULL,
  title VARCHAR(120) NOT NULL,
  state ENUM('WRITING','PUBLISHED','MATCHED','BLOCKED','ABANDONED') NOT NULL,
  artifact_id BIGINT,
  expires_at DATETIME(6) NOT NULL,
  PRIMARY KEY (username, request_id),
  INDEX attempt_expiry(state, expires_at),
  FOREIGN KEY (artifact_id) REFERENCES artifact(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS media_job (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  kind ENUM('THUMB','DELETE') NOT NULL,
  source_key VARCHAR(80) CHARACTER SET ascii NOT NULL,
  state ENUM('PENDING','RUNNING','RETRY_WAIT','SUCCEEDED','MANUAL') NOT NULL DEFAULT 'PENDING',
  attempt_no INT NOT NULL DEFAULT 0,
  failures INT NOT NULL DEFAULT 0,
  due_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  last_error VARCHAR(120),
  output_key VARCHAR(80) CHARACTER SET ascii,
  UNIQUE (kind, source_key),
  INDEX runnable(state, due_at, id)
) ENGINE=InnoDB;

-- Side tables keep existing installations compatible with the CREATE-only schema grant.
-- An exhibition without a revision row is version 1 (including pre-agent drafts).
CREATE TABLE IF NOT EXISTS exhibition_revision (
  exhibition_id BIGINT PRIMARY KEY,
  revision BIGINT NOT NULL,
  FOREIGN KEY (exhibition_id) REFERENCES exhibition(id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS curation_hint (
  username VARCHAR(32) NOT NULL,
  artifact_id BIGINT NOT NULL,
  description VARCHAR(240) NOT NULL,
  scene VARCHAR(60) NOT NULL,
  mood VARCHAR(60) NOT NULL,
  PRIMARY KEY (username,artifact_id),
  FOREIGN KEY (username,artifact_id) REFERENCES collection_entry(username,artifact_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS curation_request (
  owner VARCHAR(32) NOT NULL,
  request_id CHAR(36) CHARACTER SET ascii NOT NULL,
  fingerprint BINARY(32) NOT NULL,
  exhibition_id BIGINT,
  revision BIGINT,
  PRIMARY KEY (owner,request_id),
  FOREIGN KEY (owner,exhibition_id) REFERENCES exhibition(owner,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS museum (
  owner VARCHAR(32) PRIMARY KEY,
  name VARCHAR(60) NOT NULL,
  intro VARCHAR(600) NOT NULL DEFAULT '',
  published BOOLEAN NOT NULL DEFAULT FALSE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS artifact_report (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  artifact_id BIGINT NOT NULL,
  reporter VARCHAR(32) NOT NULL,
  category ENUM('PRIVACY','RIGHTS','CONTENT','OTHER') NOT NULL,
  detail VARCHAR(500) NOT NULL,
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  INDEX report_owner (reporter,artifact_id),
  FOREIGN KEY (artifact_id) REFERENCES artifact(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- One decision per report. Direct shelf changes are separate events without a report.
CREATE TABLE IF NOT EXISTS moderation_action (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  report_id BIGINT UNIQUE,
  artifact_id BIGINT NOT NULL,
  reviewer VARCHAR(32) NOT NULL,
  outcome ENUM('DISMISSED','SUSPENDED','ALREADY_SUSPENDED','RESTORED') NOT NULL,
  reason VARCHAR(500) NOT NULL,
  handled_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  FOREIGN KEY (report_id) REFERENCES artifact_report(id),
  FOREIGN KEY (artifact_id) REFERENCES artifact(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Existing museum profiles without a theme keep their original appearance.
CREATE TABLE IF NOT EXISTS museum_style (
  owner VARCHAR(32) PRIMARY KEY,
  theme ENUM('linen','pine','dusk') NOT NULL,
  FOREIGN KEY (owner) REFERENCES museum(owner) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS pilot_feedback (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  author VARCHAR(32) NOT NULL,
  category ENUM('IDEA','BUG','DISPUTE') NOT NULL,
  detail VARCHAR(500) NOT NULL,
  report_id BIGINT UNIQUE,
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  reply VARCHAR(500),
  reviewer VARCHAR(32),
  replied_at DATETIME(6),
  INDEX feedback_owner(author,id),
  FOREIGN KEY (report_id) REFERENCES artifact_report(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Do not invent event dates for existing holdings and exhibitions.
CREATE TABLE IF NOT EXISTS artifact_accession (
  artifact_id BIGINT PRIMARY KEY,
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  FOREIGN KEY (artifact_id) REFERENCES artifact(id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS exhibition_opening (
  exhibition_id BIGINT PRIMARY KEY,
  opened_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  FOREIGN KEY (exhibition_id) REFERENCES exhibition(id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS collection_reflection (
  username VARCHAR(32) NOT NULL,
  artifact_id BIGINT NOT NULL,
  reflection VARCHAR(500) NOT NULL,
  PRIMARY KEY (username,artifact_id),
  FOREIGN KEY (username,artifact_id) REFERENCES collection_entry(username,artifact_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Cover and featured show are preferences, not grants. Recheck visibility on every read.
CREATE TABLE IF NOT EXISTS museum_identity (
  owner VARCHAR(32) PRIMARY KEY,
  emblem VARCHAR(16) NOT NULL,
  motto VARCHAR(100) NOT NULL,
  cover_id BIGINT,
  featured_id BIGINT,
  FOREIGN KEY (owner) REFERENCES museum(owner) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
