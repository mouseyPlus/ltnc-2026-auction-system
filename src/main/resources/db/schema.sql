-- SQLite foreign keys must also be enabled on every JDBC connection at runtime.
PRAGMA foreign_keys = ON;

-- Stores registered users. Roles are assigned through USER_ROLES.
CREATE TABLE IF NOT EXISTS USERS (
    user_id INTEGER PRIMARY KEY,
    username TEXT NOT NULL UNIQUE,
    email TEXT NOT NULL UNIQUE,
    phone TEXT NOT NULL UNIQUE,
    password_hash TEXT NOT NULL,
    display_name TEXT NOT NULL,
    created_at_utc TEXT NOT NULL,
    is_active INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
    avatar_media_id INTEGER
);

-- Assigns one or more roles to each user.
CREATE TABLE IF NOT EXISTS USER_ROLES (
    user_id INTEGER NOT NULL,
    role TEXT NOT NULL CHECK (role IN ('BIDDER', 'SELLER', 'ADMIN')),
    PRIMARY KEY (user_id, role),
    FOREIGN KEY (user_id) REFERENCES USERS (user_id) ON DELETE RESTRICT
);

-- Stores products and their current owners.
CREATE TABLE IF NOT EXISTS ITEMS (
    item_id INTEGER PRIMARY KEY,
    owner_id INTEGER NOT NULL,
    name TEXT NOT NULL,
    description TEXT,
    location TEXT,
    image_path TEXT,
    -- V6 OWNER CONTACT COLUMNS START
    owner_name TEXT,
    owner_email TEXT,
    owner_phone TEXT,
    -- V6 OWNER CONTACT COLUMNS END
    category TEXT NOT NULL CHECK (category IN ('JEWELRY', 'ART', 'VEHICLE')),
    created_at_utc TEXT NOT NULL,
    is_active INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
    FOREIGN KEY (owner_id) REFERENCES USERS (user_id) ON DELETE RESTRICT
);

-- V5 SESSION TABLE START
-- Groups independent auction lots under a shared schedule and capacity.
CREATE TABLE IF NOT EXISTS AUCTION_SESSIONS (
    session_id INTEGER PRIMARY KEY,
    name TEXT NOT NULL,
    description TEXT,
    location TEXT,
    viewing_time TEXT,
    category TEXT NOT NULL CHECK (category IN ('ART', 'JEWELRY', 'VEHICLE')),
    start_time_utc TEXT NOT NULL,
    end_time_utc TEXT NOT NULL,
    submission_deadline_utc TEXT NOT NULL,
    max_lots INTEGER NOT NULL DEFAULT 15
        CHECK (typeof(max_lots) = 'integer' AND max_lots BETWEEN 1 AND 15),
    status TEXT NOT NULL
        CHECK (status IN ('DRAFT', 'OPEN', 'CLOSED', 'COMPLETED', 'CANCELED')),
    cover_media_id INTEGER,
    created_at_utc TEXT NOT NULL,
    CHECK (
        julianday(start_time_utc) IS NOT NULL
        AND julianday(end_time_utc) IS NOT NULL
        AND julianday(submission_deadline_utc) IS NOT NULL
        AND julianday(created_at_utc) IS NOT NULL
        AND julianday(end_time_utc) > julianday(start_time_utc)
        AND julianday(submission_deadline_utc) < julianday(start_time_utc)
    ),
    FOREIGN KEY (cover_media_id) REFERENCES MEDIA (media_id)
        ON DELETE RESTRICT
);
-- V5 SESSION TABLE END

-- Stores auction listings and their lifecycle status.
CREATE TABLE IF NOT EXISTS AUCTIONS (
    auction_id INTEGER PRIMARY KEY,
    item_id INTEGER NOT NULL,
    seller_id INTEGER NOT NULL,
    starting_price_vnd INTEGER NOT NULL CHECK (starting_price_vnd >= 0),
    start_time_utc TEXT NOT NULL,
    end_time_utc TEXT NOT NULL,
    status TEXT NOT NULL CHECK (
        status IN ('OPEN', 'RUNNING', 'FINISHED', 'CANCELED')
    ),
    -- V5 SESSION COLUMN START
    session_id INTEGER,
    -- V5 SESSION COLUMN END
    CHECK (end_time_utc > start_time_utc),
    FOREIGN KEY (item_id) REFERENCES ITEMS (item_id) ON DELETE RESTRICT,
    FOREIGN KEY (seller_id) REFERENCES USERS (user_id) ON DELETE RESTRICT,
    -- V5 SESSION FK START
    FOREIGN KEY (session_id) REFERENCES AUCTION_SESSIONS (session_id)
        ON DELETE RESTRICT
    -- V5 SESSION FK END
);

-- Stores every accepted bid as an immutable history record.
CREATE TABLE IF NOT EXISTS BIDS (
    bid_id INTEGER PRIMARY KEY,
    auction_id INTEGER NOT NULL,
    bidder_id INTEGER NOT NULL,
    amount_vnd INTEGER NOT NULL CHECK (amount_vnd > 0),
    bid_time_utc TEXT NOT NULL,
    FOREIGN KEY (auction_id) REFERENCES AUCTIONS (auction_id) ON DELETE RESTRICT,
    FOREIGN KEY (bidder_id) REFERENCES USERS (user_id) ON DELETE RESTRICT
);

-- A user's saved items are independent of auction status and item activity.
CREATE TABLE IF NOT EXISTS USER_FAVORITES (
    user_id INTEGER NOT NULL,
    item_id INTEGER NOT NULL,
    created_at_utc TEXT NOT NULL
        CHECK (julianday(created_at_utc) IS NOT NULL),
    PRIMARY KEY (user_id, item_id),
    FOREIGN KEY (user_id) REFERENCES USERS (user_id) ON DELETE RESTRICT,
    FOREIGN KEY (item_id) REFERENCES ITEMS (item_id) ON DELETE RESTRICT
);

-- A user's saved auction sessions are independent of session status.
CREATE TABLE IF NOT EXISTS USER_SESSION_FAVORITES (
    user_id INTEGER NOT NULL,
    session_id INTEGER NOT NULL,
    created_at_utc TEXT NOT NULL
        CHECK (julianday(created_at_utc) IS NOT NULL),
    PRIMARY KEY (user_id, session_id),
    FOREIGN KEY (user_id) REFERENCES USERS (user_id) ON DELETE RESTRICT,
    FOREIGN KEY (session_id) REFERENCES AUCTION_SESSIONS (session_id) ON DELETE RESTRICT
);

-- A stable client submission key maps to exactly one atomic item/auction result.
CREATE TABLE IF NOT EXISTS LISTING_SUBMISSIONS (
    user_id INTEGER NOT NULL,
    submission_id TEXT NOT NULL
        CHECK (
            length(submission_id) = 36
            AND substr(submission_id, 9, 1) = '-'
            AND substr(submission_id, 14, 1) = '-'
            AND substr(submission_id, 19, 1) = '-'
            AND substr(submission_id, 24, 1) = '-'
            AND length(replace(submission_id, '-', '')) = 32
            AND replace(submission_id, '-', '') NOT GLOB '*[^0-9a-f]*'
        ),
    payload_sha256 TEXT NOT NULL
        CHECK (
            length(payload_sha256) = 64
            AND payload_sha256 NOT GLOB '*[^0-9a-f]*'
        ),
    item_id INTEGER,
    auction_id INTEGER,
    created_at_utc TEXT NOT NULL CHECK (julianday(created_at_utc) IS NOT NULL),
    PRIMARY KEY (user_id, submission_id),
    UNIQUE (item_id),
    UNIQUE (auction_id),
    CHECK (
        (item_id IS NULL AND auction_id IS NULL)
        OR (
            typeof(item_id) = 'integer' AND item_id > 0
            AND typeof(auction_id) = 'integer' AND auction_id > 0
        )
    ),
    FOREIGN KEY (user_id) REFERENCES USERS (user_id) ON DELETE RESTRICT,
    FOREIGN KEY (item_id) REFERENCES ITEMS (item_id) ON DELETE RESTRICT,
    FOREIGN KEY (auction_id) REFERENCES AUCTIONS (auction_id) ON DELETE RESTRICT
);

-- Stores optional category-specific details collected for an item.
CREATE TABLE IF NOT EXISTS ITEM_DETAILS (
    item_id INTEGER PRIMARY KEY,
    category_detail TEXT
        CHECK (
            category_detail IS NULL
            OR length(trim(category_detail)) BETWEEN 1 AND 250
        ),
    signature TEXT
        CHECK (
            signature IS NULL
            OR signature IN ('SIGNED', 'UNSIGNED', 'NOT_SURE')
        ),
    provenance TEXT
        CHECK (
            provenance IS NULL
            OR length(trim(provenance)) BETWEEN 1 AND 2000
        ),
    item_condition TEXT
        CHECK (
            item_condition IS NULL
            OR length(trim(item_condition)) BETWEEN 1 AND 500
        ),
    FOREIGN KEY (item_id) REFERENCES ITEMS (item_id) ON DELETE RESTRICT
);

-- Stores the seller contact collected for an auction listing.
CREATE TABLE IF NOT EXISTS LISTING_CONTACTS (
    auction_id INTEGER PRIMARY KEY,
    full_name TEXT NOT NULL
        CHECK (length(trim(full_name)) BETWEEN 1 AND 160),
    email TEXT NOT NULL
        CHECK (length(email) BETWEEN 3 AND 254),
    country_code TEXT NOT NULL
        CHECK (
            length(country_code) BETWEEN 2 AND 5
            AND substr(country_code, 1, 1) = '+'
        ),
    phone TEXT NOT NULL
        CHECK (length(phone) BETWEEN 7 AND 15),
    FOREIGN KEY (auction_id) REFERENCES AUCTIONS (auction_id) ON DELETE RESTRICT
);

-- Media is PENDING until its complete upload is verified. PENDING rows have
-- no verified metadata; READY rows have verified bytes and may be referenced.
-- File writes are coordinated by the future storage service, not by SQLite.
CREATE TABLE IF NOT EXISTS MEDIA (
    media_id INTEGER PRIMARY KEY,
    upload_id TEXT NOT NULL UNIQUE
        CHECK (
            length(upload_id) = 36
            AND substr(upload_id, 9, 1) = '-'
            AND substr(upload_id, 14, 1) = '-'
            AND substr(upload_id, 19, 1) = '-'
            AND substr(upload_id, 24, 1) = '-'
            AND length(replace(upload_id, '-', '')) = 32
            AND replace(upload_id, '-', '') NOT GLOB '*[^0-9a-f]*'
        ),
    uploaded_by_user_id INTEGER NOT NULL,
    storage_key TEXT NOT NULL UNIQUE
        CHECK (
            length(storage_key) = 36
            AND substr(storage_key, 9, 1) = '-'
            AND substr(storage_key, 14, 1) = '-'
            AND substr(storage_key, 19, 1) = '-'
            AND substr(storage_key, 24, 1) = '-'
            AND length(replace(storage_key, '-', '')) = 32
            AND replace(storage_key, '-', '') NOT GLOB '*[^0-9a-f]*'
        ),
    state TEXT NOT NULL CHECK (state IN ('PENDING', 'READY')),
    expected_size_bytes INTEGER NOT NULL
        CHECK (
            typeof(expected_size_bytes) = 'integer'
            AND expected_size_bytes BETWEEN 1 AND 10485760
        ),
    next_offset INTEGER NOT NULL DEFAULT 0
        CHECK (
            typeof(next_offset) = 'integer'
            AND next_offset BETWEEN 0 AND expected_size_bytes
        ),
    size_bytes INTEGER,
    content_type TEXT,
    sha256 TEXT,
    created_at_utc TEXT NOT NULL,
    expires_at_utc TEXT NOT NULL,
    completed_at_utc TEXT,
    CHECK (
        (
            state = 'PENDING'
            AND size_bytes IS NULL
            AND content_type IS NULL
            AND sha256 IS NULL
            AND completed_at_utc IS NULL
        )
        OR
        (
            state = 'READY'
            AND next_offset = expected_size_bytes
            AND typeof(size_bytes) = 'integer'
            AND size_bytes = expected_size_bytes
            AND content_type IS NOT NULL
            AND content_type IN ('image/jpeg', 'image/png')
            AND sha256 IS NOT NULL
            AND length(sha256) = 64
            AND sha256 NOT GLOB '*[^0-9a-f]*'
            AND completed_at_utc IS NOT NULL
        )
    ),
    FOREIGN KEY (uploaded_by_user_id) REFERENCES USERS (user_id) ON DELETE RESTRICT
);

-- A receipt and MEDIA.next_offset are committed together only after the
-- future storage service has fsynced the corresponding staging-file bytes.
CREATE TABLE IF NOT EXISTS MEDIA_UPLOAD_CHUNKS (
    media_id INTEGER NOT NULL,
    byte_offset INTEGER NOT NULL
        CHECK (typeof(byte_offset) = 'integer' AND byte_offset >= 0),
    byte_length INTEGER NOT NULL
        CHECK (typeof(byte_length) = 'integer' AND byte_length BETWEEN 1 AND 24576),
    sha256 TEXT NOT NULL
        CHECK (
            length(sha256) = 64
            AND sha256 NOT GLOB '*[^0-9a-f]*'
        ),
    created_at_utc TEXT NOT NULL,
    PRIMARY KEY (media_id, byte_offset),
    FOREIGN KEY (media_id) REFERENCES MEDIA (media_id) ON DELETE CASCADE
);

-- Gallery rows are references; they do not change MEDIA.state.
CREATE TABLE IF NOT EXISTS ITEM_MEDIA (
    item_id INTEGER NOT NULL,
    media_id INTEGER NOT NULL,
    position INTEGER NOT NULL
        CHECK (typeof(position) = 'integer' AND position BETWEEN 0 AND 5),
    is_cover INTEGER NOT NULL
        CHECK (typeof(is_cover) = 'integer' AND is_cover IN (0, 1)),
    UNIQUE (item_id, media_id),
    FOREIGN KEY (item_id) REFERENCES ITEMS (item_id) ON DELETE RESTRICT,
    FOREIGN KEY (media_id) REFERENCES MEDIA (media_id) ON DELETE RESTRICT
);

-- Allows multiple historical auctions while permitting only one OPEN or
-- RUNNING auction for an item at a time.
CREATE UNIQUE INDEX IF NOT EXISTS ux_auctions_active_item
    ON AUCTIONS (item_id)
    WHERE status IN ('OPEN', 'RUNNING');

-- Supports retrieving all historical auctions for an item.
CREATE INDEX IF NOT EXISTS idx_auctions_item_id
    ON AUCTIONS (item_id);

-- Supports owner inventory lookups.
CREATE INDEX IF NOT EXISTS idx_items_owner_id
    ON ITEMS (owner_id);

-- Supports auction listings by lifecycle status and start time.
CREATE INDEX IF NOT EXISTS idx_auctions_status_start_time
    ON AUCTIONS (status, start_time_utc);

-- Supports chronological bid history for an auction.
CREATE INDEX IF NOT EXISTS idx_bids_auction_time
    ON BIDS (auction_id, bid_time_utc, bid_id);

-- Supports a bidder's bid history.
CREATE INDEX IF NOT EXISTS idx_bids_bidder_time
    ON BIDS (bidder_id, bid_time_utc, bid_id);

-- Supports highest-bid lookup, with bid_id providing deterministic tie ordering.
CREATE INDEX IF NOT EXISTS idx_bids_auction_amount
    ON BIDS (auction_id, amount_vnd DESC, bid_time_utc ASC, bid_id ASC);

-- The position index enforces one gallery entry per item/position and supports
-- deterministic gallery retrieval.
CREATE UNIQUE INDEX IF NOT EXISTS ux_item_media_position
    ON ITEM_MEDIA (item_id, position);

-- A gallery may have at most one cover; the item-creation service requires one.
CREATE UNIQUE INDEX IF NOT EXISTS ux_item_media_cover
    ON ITEM_MEDIA (item_id)
    WHERE is_cover = 1;

-- Supports reverse-reference and cleanup checks for media.
CREATE INDEX IF NOT EXISTS idx_item_media_media_id
    ON ITEM_MEDIA (media_id);

CREATE INDEX IF NOT EXISTS idx_media_owner_state_expiry
    ON MEDIA (uploaded_by_user_id, state, expires_at_utc);

-- V5 SESSION OBJECTS START
-- Supports retrieving lots and counting capacity for a session.
CREATE INDEX IF NOT EXISTS idx_auctions_session_id
    ON AUCTIONS (session_id);

-- Validates session eligibility, item category, schedule, and capacity.
CREATE TRIGGER IF NOT EXISTS trg_auctions_session_insert
BEFORE INSERT ON AUCTIONS
WHEN NEW.session_id IS NOT NULL
BEGIN
    SELECT CASE
        WHEN NEW.status <> 'OPEN'
        THEN RAISE(ABORT, 'session auctions must start OPEN')
    END;
    SELECT CASE
        WHEN NOT EXISTS (
            SELECT 1
            FROM AUCTION_SESSIONS
            WHERE session_id = NEW.session_id
              AND status = 'OPEN'
              AND julianday(submission_deadline_utc) IS NOT NULL
              AND julianday('now') IS NOT NULL
              AND julianday('now') < julianday(submission_deadline_utc)
        )
        THEN RAISE(ABORT, 'session is not accepting submissions')
    END;
    SELECT CASE
        WHEN NOT EXISTS (
            SELECT 1
            FROM ITEMS i
            JOIN AUCTION_SESSIONS s ON s.session_id = NEW.session_id
            WHERE i.item_id = NEW.item_id
              AND i.category = s.category
        )
        THEN RAISE(ABORT, 'item category does not match session category')
    END;
    SELECT CASE
        WHEN NOT EXISTS (
            SELECT 1
            FROM AUCTION_SESSIONS
            WHERE session_id = NEW.session_id
              AND start_time_utc = NEW.start_time_utc
              AND end_time_utc = NEW.end_time_utc
        )
        THEN RAISE(ABORT, 'auction schedule does not match session schedule')
    END;
    SELECT CASE
        WHEN (
            SELECT COUNT(*)
            FROM AUCTIONS
            WHERE session_id = NEW.session_id
        ) >= (
            SELECT max_lots
            FROM AUCTION_SESSIONS
            WHERE session_id = NEW.session_id
        )
        THEN RAISE(ABORT, 'session lot capacity exceeded')
    END;
END;

-- Assignment is supplied at insert and cannot be changed afterwards.
CREATE TRIGGER IF NOT EXISTS trg_auctions_session_immutable
BEFORE UPDATE OF session_id ON AUCTIONS
WHEN NEW.session_id IS NOT OLD.session_id
BEGIN
    SELECT RAISE(ABORT, 'auction session assignment is immutable');
END;

-- Session auction times must remain aligned if an auction is edited.
CREATE TRIGGER IF NOT EXISTS trg_auctions_session_schedule_update
BEFORE UPDATE OF start_time_utc, end_time_utc ON AUCTIONS
WHEN OLD.session_id IS NOT NULL
 AND NOT EXISTS (
    SELECT 1
    FROM AUCTION_SESSIONS
    WHERE session_id = OLD.session_id
      AND start_time_utc = NEW.start_time_utc
      AND end_time_utc = NEW.end_time_utc
 )
BEGIN
    SELECT RAISE(ABORT, 'auction schedule does not match session schedule');
END;

-- Do not allow item edits to invalidate an existing session lot.
CREATE TRIGGER IF NOT EXISTS trg_items_session_category_update
BEFORE UPDATE OF category ON ITEMS
WHEN NEW.category IS NOT OLD.category
 AND EXISTS (
    SELECT 1
    FROM AUCTIONS a
    JOIN AUCTION_SESSIONS s ON s.session_id = a.session_id
    WHERE a.item_id = OLD.item_id
      AND NEW.category <> s.category
 )
BEGIN
    SELECT RAISE(ABORT, 'item category conflicts with session category');
END;

-- The first submitted lot fixes the session's category and schedule.
CREATE TRIGGER IF NOT EXISTS trg_sessions_schedule_immutable
BEFORE UPDATE OF category, start_time_utc, end_time_utc,
                 submission_deadline_utc ON AUCTION_SESSIONS
WHEN EXISTS (
    SELECT 1 FROM AUCTIONS WHERE session_id = OLD.session_id
)
 AND (
    NEW.category IS NOT OLD.category
    OR NEW.start_time_utc IS NOT OLD.start_time_utc
    OR NEW.end_time_utc IS NOT OLD.end_time_utc
    OR NEW.submission_deadline_utc IS NOT OLD.submission_deadline_utc
 )
BEGIN
    SELECT RAISE(ABORT, 'session schedule/category is immutable after submission');
END;

-- A session cannot be shrunk below its existing lot count.
CREATE TRIGGER IF NOT EXISTS trg_sessions_capacity_update
BEFORE UPDATE OF max_lots ON AUCTION_SESSIONS
WHEN NEW.max_lots < (
    SELECT COUNT(*)
    FROM AUCTIONS
    WHERE session_id = OLD.session_id
)
BEGIN
    SELECT RAISE(ABORT, 'max_lots is below existing lot count');
END;

-- A submitted session lot permanently occupies its session slot.
CREATE TRIGGER IF NOT EXISTS trg_auctions_session_delete
BEFORE DELETE ON AUCTIONS
WHEN OLD.session_id IS NOT NULL
BEGIN
    SELECT RAISE(ABORT, 'session lot registrations cannot be deleted');
END;
-- V5 SESSION OBJECTS END

-- Supports ordered retrieval of each user's favorites.
CREATE INDEX IF NOT EXISTS idx_user_favorites_user_created_item
    ON USER_FAVORITES (user_id, created_at_utc DESC, item_id ASC);

-- Supports ordered retrieval of each user's saved auction sessions.
CREATE INDEX IF NOT EXISTS idx_user_session_favorites_user_created_session
    ON USER_SESSION_FAVORITES (user_id, created_at_utc DESC, session_id ASC);