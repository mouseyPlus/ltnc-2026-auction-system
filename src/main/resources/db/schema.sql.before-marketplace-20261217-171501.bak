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
    is_active INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1))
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
    category TEXT NOT NULL CHECK (category IN ('ART', 'JEWELRY', 'VEHICLE')),
    start_time_utc TEXT NOT NULL,
    end_time_utc TEXT NOT NULL,
    submission_deadline_utc TEXT NOT NULL,
    max_lots INTEGER NOT NULL DEFAULT 15
        CHECK (typeof(max_lots) = 'integer' AND max_lots BETWEEN 1 AND 15),
    status TEXT NOT NULL
        CHECK (status IN ('DRAFT', 'OPEN', 'CLOSED', 'COMPLETED', 'CANCELED')),
    created_at_utc TEXT NOT NULL,
    CHECK (
        julianday(start_time_utc) IS NOT NULL
        AND julianday(end_time_utc) IS NOT NULL
        AND julianday(submission_deadline_utc) IS NOT NULL
        AND julianday(created_at_utc) IS NOT NULL
        AND julianday(end_time_utc) > julianday(start_time_utc)
        AND julianday(submission_deadline_utc) < julianday(start_time_utc)
    )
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