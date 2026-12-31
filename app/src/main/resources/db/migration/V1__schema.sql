-- 粗大ごみ収集予約: 基本の表と、DB で書けなくする不正な状態の制約。
-- 日時はすべて timestamptz（時点）で持つ。日付の境界は日本時間（Asia/Tokyo）で切る。
-- 金額はすべて円の整数（integer）で持ち、負の値は CHECK で拒否する。

-- ===== 地区・町名・業者・祝日（別紙1） =====
CREATE TABLE vendor (
    id   smallint PRIMARY KEY,
    name text NOT NULL UNIQUE CHECK (name <> '')
);

CREATE TABLE district (
    id        smallint PRIMARY KEY,
    code      text NOT NULL UNIQUE CHECK (code ~ '^[A-Z]+$'),
    name      text NOT NULL UNIQUE CHECK (name <> ''),
    -- 地区ごとに業者は 1 社。1 社が複数地区を持つことは別紙1に無いため一意にする。
    vendor_id smallint NOT NULL UNIQUE REFERENCES vendor (id)
);

CREATE TABLE district_collection_weekday (
    district_id smallint NOT NULL REFERENCES district (id),
    -- ISO 曜日番号（1=月 ... 7=日）
    iso_weekday smallint NOT NULL CHECK (iso_weekday BETWEEN 1 AND 7),
    PRIMARY KEY (district_id, iso_weekday)
);

CREATE TABLE town (
    id          smallint PRIMARY KEY,
    name        text NOT NULL UNIQUE CHECK (name <> ''),
    district_id smallint NOT NULL REFERENCES district (id),
    -- 申込の (town_id, district_id) を複合外部キーで縛り、町名と地区の食い違いを書けなくする。
    UNIQUE (id, district_id)
);

CREATE TABLE holiday (
    holiday_date date PRIMARY KEY,
    name         text NOT NULL CHECK (name <> '')
);

-- ===== 品目と手数料（別紙2） =====
CREATE TABLE item (
    id       smallint PRIMARY KEY,
    name     text NOT NULL UNIQUE CHECK (name <> ''),
    -- 受け付けない品目（テレビ等）は accepted = false、手数料なし。
    accepted boolean NOT NULL,
    fee_yen  integer,
    CONSTRAINT item_fee_matches_acceptance CHECK (
        (accepted AND fee_yen IS NOT NULL AND fee_yen > 0)
        OR (NOT accepted AND fee_yen IS NULL)
    ),
    -- 申込明細から (id, accepted, fee_yen) を参照させ、受け付けない品目と表と違う単価を書けなくする。
    UNIQUE (id, accepted, fee_yen)
);

-- ===== 利用者（職員・業者） =====
CREATE TABLE user_account (
    id                       bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    login_id                 text NOT NULL UNIQUE CHECK (login_id ~ '^[a-z0-9-]{3,32}$'),
    display_name             text NOT NULL CHECK (display_name <> ''),
    role                     text NOT NULL CHECK (role IN ('STAFF', 'VENDOR')),
    vendor_id                smallint REFERENCES vendor (id),
    -- NULL の間はログインできない（初回パスワードは起動時に環境変数から設定する）。
    password_hash            text CHECK (password_hash IS NULL OR password_hash <> ''),
    password_change_required boolean NOT NULL DEFAULT true,
    created_at               timestamptz NOT NULL,
    -- 業者の利用者だけが業者に属する。職員は業者に属さない。
    CONSTRAINT user_account_vendor_matches_role CHECK ((role = 'VENDOR') = (vendor_id IS NOT NULL))
);

-- ===== 収集の枠（地区 × 収集日） =====
-- 行が存在する (地区, 日付) だけが収集日。申込はこの行を外部キーで参照する。
CREATE TABLE collection_slot (
    district_id       smallint NOT NULL REFERENCES district (id),
    collection_date   date NOT NULL CHECK (collection_date BETWEEN DATE '2027-04-06' AND DATE '2027-09-30'),
    -- 日付の曜日。地区の収集曜日を外部キーで参照し、収集しない曜日の枠を作れなくする。
    iso_weekday       smallint GENERATED ALWAYS AS (extract(isodow FROM collection_date)::smallint) STORED,
    max_reservations  smallint NOT NULL DEFAULT 30 CHECK (max_reservations = 30),
    max_items         smallint NOT NULL DEFAULT 60 CHECK (max_items = 60),
    -- 枠を使っている申込（支払待ち・確定）の件数と合計個数。reservation のトリガだけが更新する。
    reserved_count    smallint NOT NULL DEFAULT 0,
    reserved_items    smallint NOT NULL DEFAULT 0,
    PRIMARY KEY (district_id, collection_date),
    FOREIGN KEY (district_id, iso_weekday) REFERENCES district_collection_weekday (district_id, iso_weekday),
    CONSTRAINT slot_count_within_capacity CHECK (reserved_count BETWEEN 0 AND max_reservations),
    CONSTRAINT slot_items_within_capacity CHECK (reserved_items BETWEEN 0 AND max_items)
);

-- ===== 申込 =====
CREATE TABLE reservation (
    id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    reception_no      text NOT NULL UNIQUE CHECK (reception_no ~ '^[0-9A-Z-]{6,20}$'),
    -- 確認画面 URL のトークンは平文で持たず SHA-256 だけを持つ（32 バイト）。
    access_token_hash bytea NOT NULL UNIQUE CHECK (octet_length(access_token_hash) = 32),
    channel           text NOT NULL CHECK (channel IN ('ONLINE', 'PHONE')),
    status            text NOT NULL CHECK (status IN ('PENDING_PAYMENT', 'CONFIRMED', 'CANCELLED', 'EXPIRED')),
    town_id           smallint NOT NULL,
    district_id       smallint NOT NULL,
    collection_date   date NOT NULL,
    applicant_name    text NOT NULL CHECK (applicant_name <> ''),
    address           text NOT NULL CHECK (address <> ''),
    phone             text NOT NULL CHECK (phone ~ '^[0-9-]{10,13}$'),
    email             text NOT NULL CHECK (email LIKE '%_@_%'),
    put_out_place     text NOT NULL CHECK (put_out_place <> ''),
    -- 1 回の申込は合計 10 個まで（依頼書 3.1）。明細との一致は遅延制約トリガで確かめる。
    total_items       smallint NOT NULL CHECK (total_items BETWEEN 1 AND 10),
    total_fee_yen     integer NOT NULL CHECK (total_fee_yen >= 0),
    -- 支払待ちの枠の仮押さえ期限（Q-1: 30 分）。支払待ちのときだけ値を持つ。
    hold_expires_at   timestamptz,
    collection_result text CHECK (collection_result IN ('COLLECTED', 'NOT_PUT_OUT')),
    collection_result_at timestamptz,
    created_by_user_id bigint REFERENCES user_account (id),
    created_at        timestamptz NOT NULL,
    updated_at        timestamptz NOT NULL,
    FOREIGN KEY (town_id, district_id) REFERENCES town (id, district_id),
    FOREIGN KEY (district_id, collection_date) REFERENCES collection_slot (district_id, collection_date),
    CONSTRAINT reservation_hold_only_when_pending CHECK ((status = 'PENDING_PAYMENT') = (hold_expires_at IS NOT NULL)),
    CONSTRAINT reservation_result_pair CHECK ((collection_result IS NULL) = (collection_result_at IS NULL)),
    -- 電話の代理入力は入力した職員を必ず残す。
    CONSTRAINT reservation_phone_has_staff CHECK (channel = 'ONLINE' OR created_by_user_id IS NOT NULL)
);
CREATE INDEX reservation_slot_idx ON reservation (district_id, collection_date);
CREATE INDEX reservation_phone_idx ON reservation (phone);

CREATE TABLE reservation_item (
    reservation_id bigint NOT NULL REFERENCES reservation (id),
    item_id        smallint NOT NULL,
    -- 常に true。品目の (id, accepted) を参照させ、受け付けない品目を拒否する。
    item_accepted  boolean NOT NULL DEFAULT true CHECK (item_accepted),
    quantity       smallint NOT NULL CHECK (quantity BETWEEN 1 AND 10),
    -- 手数料（別紙2 の表の金額そのもの。外部キーで表と一致させる）。
    unit_fee_yen   integer NOT NULL CHECK (unit_fee_yen > 0),
    PRIMARY KEY (reservation_id, item_id),
    FOREIGN KEY (item_id, item_accepted, unit_fee_yen) REFERENCES item (id, accepted, fee_yen)
);

-- 申込の合計個数・合計手数料が明細と一致することを、取引の終わり（COMMIT 時）に確かめる。
CREATE FUNCTION assert_reservation_totals(rid bigint) RETURNS void
    LANGUAGE plpgsql AS
$$
DECLARE
    sum_items   integer;
    sum_fee     integer;
    head_items  integer;
    head_fee    integer;
BEGIN
    SELECT total_items, total_fee_yen INTO head_items, head_fee FROM reservation WHERE id = rid;
    IF NOT FOUND THEN
        RETURN;
    END IF;
    SELECT coalesce(sum(quantity), 0), coalesce(sum(quantity * unit_fee_yen), 0)
      INTO sum_items, sum_fee
      FROM reservation_item WHERE reservation_id = rid;
    IF sum_items <> head_items OR sum_fee <> head_fee THEN
        RAISE EXCEPTION 'reservation % totals mismatch: items %/% fee %/%', rid, head_items, sum_items, head_fee, sum_fee
            USING ERRCODE = 'check_violation', CONSTRAINT = 'reservation_totals_match_items';
    END IF;
END;
$$;

CREATE FUNCTION check_reservation_totals() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF TG_TABLE_NAME = 'reservation' THEN
        PERFORM assert_reservation_totals(NEW.id);
        RETURN NULL;
    END IF;
    -- 明細を別の申込へ付け替えたときは、元の申込も確かめる。
    IF TG_OP IN ('UPDATE', 'DELETE') THEN
        PERFORM assert_reservation_totals(OLD.reservation_id);
    END IF;
    IF TG_OP IN ('INSERT', 'UPDATE') THEN
        PERFORM assert_reservation_totals(NEW.reservation_id);
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER reservation_totals_match_items
    AFTER INSERT OR UPDATE ON reservation
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_reservation_totals();

CREATE CONSTRAINT TRIGGER reservation_item_totals_match
    AFTER INSERT OR UPDATE OR DELETE ON reservation_item
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_reservation_totals();

-- 枠の件数・個数を、申込の行（支払待ち・確定のもの）から DB が自動で足し引きする。
-- collection_slot 行の UPDATE は行ロックを取るため、同時の申込も 1 件ずつ CHECK（30 件・60 個）に掛かる。
CREATE FUNCTION track_slot_usage() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    old_holds boolean := TG_OP IN ('UPDATE', 'DELETE') AND OLD.status IN ('PENDING_PAYMENT', 'CONFIRMED');
    new_holds boolean := TG_OP IN ('INSERT', 'UPDATE') AND NEW.status IN ('PENDING_PAYMENT', 'CONFIRMED');
BEGIN
    IF old_holds AND new_holds AND OLD.district_id = NEW.district_id AND OLD.collection_date = NEW.collection_date THEN
        IF NEW.total_items <> OLD.total_items THEN
            UPDATE collection_slot SET reserved_items = reserved_items + NEW.total_items - OLD.total_items
             WHERE district_id = NEW.district_id AND collection_date = NEW.collection_date;
        END IF;
        RETURN NULL;
    END IF;
    -- 別の枠へ移すときは、2 つの枠の行を決まった順（地区・日付）で先にロックする。
    -- 逆向きに移す 2 つの取引が互いの枠を待ってデッドロックするのを防ぐ。
    -- FOR UPDATE だと外部キーの確認（FOR KEY SHARE）とぶつかるので、件数の更新と同じ強さ（NO KEY UPDATE）にする。
    IF old_holds AND new_holds THEN
        PERFORM 1 FROM collection_slot
         WHERE (district_id, collection_date) IN ((OLD.district_id, OLD.collection_date), (NEW.district_id, NEW.collection_date))
         ORDER BY district_id, collection_date
           FOR NO KEY UPDATE;
    END IF;
    IF old_holds THEN
        UPDATE collection_slot SET reserved_count = reserved_count - 1, reserved_items = reserved_items - OLD.total_items
         WHERE district_id = OLD.district_id AND collection_date = OLD.collection_date;
    END IF;
    IF new_holds THEN
        UPDATE collection_slot SET reserved_count = reserved_count + 1, reserved_items = reserved_items + NEW.total_items
         WHERE district_id = NEW.district_id AND collection_date = NEW.collection_date;
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER reservation_tracks_slot_usage
    AFTER INSERT OR UPDATE OF status, total_items, district_id, collection_date OR DELETE ON reservation
    FOR EACH ROW EXECUTE FUNCTION track_slot_usage();

-- 枠の件数・個数は、上のトリガ（入れ子の深さ 2 以上）からしか書き換えられない。
CREATE FUNCTION guard_slot_counters() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF TG_OP = 'INSERT' AND (NEW.reserved_count <> 0 OR NEW.reserved_items <> 0) THEN
        RAISE EXCEPTION 'collection_slot counters must start at 0'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'slot_counters_by_trigger_only';
    END IF;
    IF TG_OP = 'UPDATE' AND pg_trigger_depth() < 2
       AND (NEW.reserved_count <> OLD.reserved_count OR NEW.reserved_items <> OLD.reserved_items) THEN
        RAISE EXCEPTION 'collection_slot counters are maintained by reservation triggers only'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'slot_counters_by_trigger_only';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER collection_slot_guard_counters
    BEFORE INSERT OR UPDATE ON collection_slot
    FOR EACH ROW EXECUTE FUNCTION guard_slot_counters();

-- ===== 支払（Q-4: 1 件の申込に支払は複数あり得るが、有効なのは最新の 1 つだけ） =====
CREATE TABLE payment (
    id                    bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    reservation_id        bigint NOT NULL REFERENCES reservation (id),
    -- 決済会社の payment_id。POST /payments の応答で決まる。
    provider_payment_id   text NOT NULL UNIQUE CHECK (provider_payment_id <> ''),
    order_id              text NOT NULL CHECK (order_id <> ''),
    amount_yen            integer NOT NULL CHECK (amount_yen > 0),
    status                text NOT NULL CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED')),
    -- 有効な支払かどうか。やり直しで新しい支払を作ったら古い方は false にする。
    is_current            boolean NOT NULL,
    -- 決済会社が通知に書いた発生時刻（Q-5: 保持するが集計の軸には使わない）。
    provider_occurred_at  timestamptz,
    -- 市の仕組みが支払済み（または失敗）を確かめた時刻（Q-5: 集計の入金日の軸）。
    verified_at           timestamptz,
    -- 返金として決済会社へ送った（送る予定の）金額の累計。refund 表のトリガだけが更新する。
    refund_committed_yen  integer NOT NULL DEFAULT 0,
    created_at            timestamptz NOT NULL,
    CONSTRAINT payment_refund_within_amount CHECK (refund_committed_yen BETWEEN 0 AND amount_yen),
    CONSTRAINT payment_settled_has_times CHECK (
        (status = 'PENDING' AND provider_occurred_at IS NULL AND verified_at IS NULL)
        OR (status IN ('SUCCEEDED', 'FAILED') AND provider_occurred_at IS NOT NULL AND verified_at IS NOT NULL)
    ),
    -- 返金は支払済みの支払にだけできる。
    CONSTRAINT payment_refund_only_succeeded CHECK (refund_committed_yen = 0 OR status = 'SUCCEEDED')
);
-- 1 件の申込につき有効な支払は最大 1 つ（Q-4）。
CREATE UNIQUE INDEX payment_one_current_per_reservation ON payment (reservation_id) WHERE is_current;

-- 支払の金額・相手・決済会社の番号は後から変えられない。決まった結果（成功・失敗）と時刻も変えられない。
-- 返金の累計は refund のトリガ（入れ子の深さ 2 以上）からしか書き換えられない。
CREATE FUNCTION guard_payment() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.refund_committed_yen <> 0 THEN
            RAISE EXCEPTION 'payment.refund_committed_yen must start at 0'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'payment_refund_by_trigger_only';
        END IF;
        RETURN NEW;
    END IF;
    IF NEW.reservation_id <> OLD.reservation_id OR NEW.provider_payment_id <> OLD.provider_payment_id
       OR NEW.order_id <> OLD.order_id OR NEW.amount_yen <> OLD.amount_yen OR NEW.created_at <> OLD.created_at THEN
        RAISE EXCEPTION 'payment % identity and amount are immutable', OLD.id
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payment_immutable';
    END IF;
    IF OLD.status <> 'PENDING' AND (NEW.status <> OLD.status
       OR NEW.provider_occurred_at IS DISTINCT FROM OLD.provider_occurred_at
       OR NEW.verified_at IS DISTINCT FROM OLD.verified_at) THEN
        RAISE EXCEPTION 'payment % is already settled', OLD.id
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payment_settled_is_final';
    END IF;
    IF NEW.refund_committed_yen <> OLD.refund_committed_yen AND pg_trigger_depth() < 2 THEN
        RAISE EXCEPTION 'payment.refund_committed_yen is maintained by refund triggers only'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payment_refund_by_trigger_only';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER payment_guard
    BEFORE INSERT OR UPDATE ON payment
    FOR EACH ROW EXECUTE FUNCTION guard_payment();

-- ===== 決済通知の受信記録（別紙4: 同じ通知が 2 回届く） =====
CREATE TABLE payment_event (
    -- 同じ event_id は 1 回しか入らない。INSERT ... ON CONFLICT DO NOTHING で処理済みを判定する。
    event_id            text PRIMARY KEY CHECK (event_id <> ''),
    event_type          text NOT NULL CHECK (event_type IN ('payment.succeeded', 'payment.failed')),
    provider_payment_id text NOT NULL,
    order_id            text NOT NULL,
    amount_yen          integer NOT NULL CHECK (amount_yen >= 0),
    occurred_at         timestamptz NOT NULL,
    received_at         timestamptz NOT NULL,
    raw_body            text NOT NULL
);

-- ===== 返金（Q-4・Q-6・別紙4） =====
CREATE TABLE refund (
    id                 bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    payment_id         bigint NOT NULL REFERENCES payment (id),
    -- 決済会社へ送る request_id。DB に先に残してから送り、再送も同じ値を使う。
    request_id         uuid NOT NULL UNIQUE,
    amount_yen         integer NOT NULL CHECK (amount_yen > 0),
    -- REQUESTED: 送る前／返事待ち／結果不明（再送対象）。SUCCEEDED: 返金済みを確かめた。
    -- FAILED: 返金されていないことを確かめた（上限の累計から外れる）。
    status             text NOT NULL CHECK (status IN ('REQUESTED', 'SUCCEEDED', 'FAILED')),
    reason             text NOT NULL CHECK (reason IN (
                           'CANCELLED', 'ITEMS_REDUCED', 'STAFF_DECISION', 'LATE_PAYMENT',
                           'SUPERSEDED_PAYMENT', 'SLOT_UNAVAILABLE', 'AFTER_DEADLINE')),
    reason_note        text,
    requested_by_user_id bigint REFERENCES user_account (id),
    requested_at       timestamptz NOT NULL,
    provider_refund_id text UNIQUE,
    -- 市の仕組みが返金済みを確かめた時刻（集計の返金日の軸）。
    verified_at        timestamptz,
    attempt_count      integer NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    last_error         text,
    -- 連続失敗などで職員の確認が要る印（Q-6）。
    needs_attention    boolean NOT NULL DEFAULT false,
    CONSTRAINT refund_verified_when_succeeded CHECK ((status = 'SUCCEEDED') = (verified_at IS NOT NULL)),
    CONSTRAINT refund_staff_decision_has_staff CHECK (
        reason <> 'STAFF_DECISION' OR (requested_by_user_id IS NOT NULL AND reason_note IS NOT NULL AND reason_note <> ''))
);
CREATE INDEX refund_payment_idx ON refund (payment_id);

-- 返金の相手・金額・request_id は後から変えられない。確かめた結果（SUCCEEDED・FAILED）は変えられない。
CREATE FUNCTION guard_refund() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF NEW.payment_id <> OLD.payment_id OR NEW.request_id <> OLD.request_id OR NEW.amount_yen <> OLD.amount_yen THEN
        RAISE EXCEPTION 'refund % payment, request_id and amount are immutable', OLD.id
            USING ERRCODE = 'check_violation', CONSTRAINT = 'refund_immutable';
    END IF;
    IF OLD.status <> 'REQUESTED' AND (NEW.status <> OLD.status OR NEW.verified_at IS DISTINCT FROM OLD.verified_at) THEN
        RAISE EXCEPTION 'refund % is already settled', OLD.id
            USING ERRCODE = 'check_violation', CONSTRAINT = 'refund_settled_is_final';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER refund_guard
    BEFORE UPDATE ON refund
    FOR EACH ROW EXECUTE FUNCTION guard_refund();

-- 支払ごとの返金累計（FAILED を除く）を payment.refund_committed_yen に足し引きする。
-- payment 行の UPDATE は行ロックを取るため、同時の返金も 1 件ずつ CHECK に掛かる。
CREATE FUNCTION track_refund_commitment() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    old_part integer := 0;
    new_part integer := 0;
BEGIN
    IF TG_OP = 'UPDATE' AND OLD.status <> 'FAILED' THEN
        old_part := OLD.amount_yen;
    END IF;
    IF NEW.status <> 'FAILED' THEN
        new_part := NEW.amount_yen;
    END IF;
    IF new_part <> old_part THEN
        UPDATE payment SET refund_committed_yen = refund_committed_yen + new_part - old_part WHERE id = NEW.payment_id;
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER refund_tracks_commitment
    AFTER INSERT OR UPDATE OF status ON refund
    FOR EACH ROW EXECUTE FUNCTION track_refund_commitment();

-- ===== メール送信の記録（5.1: 送れなかったことを職員に分かるようにする） =====
CREATE TABLE mail_log (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    reservation_id bigint NOT NULL REFERENCES reservation (id),
    kind           text NOT NULL CHECK (kind IN (
                       'APPLICATION_RECEIVED', 'PAYMENT_COMPLETED', 'CHANGED', 'CANCELLED', 'REFUNDED')),
    to_address     text NOT NULL CHECK (to_address <> ''),
    subject        text NOT NULL,
    status         text NOT NULL CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    attempted_at   timestamptz,
    error_message  text,
    created_at     timestamptz NOT NULL,
    CONSTRAINT mail_failed_has_error CHECK ((status = 'FAILED') = (error_message IS NOT NULL)),
    CONSTRAINT mail_attempted_when_done CHECK (status = 'PENDING' OR attempted_at IS NOT NULL)
);
CREATE INDEX mail_log_failed_idx ON mail_log (reservation_id) WHERE status = 'FAILED';

-- ===== 監査ログ（6 章: だれが・いつ・何をしたか） =====
CREATE TABLE audit_log (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    occurred_at   timestamptz NOT NULL,
    actor_type    text NOT NULL CHECK (actor_type IN ('RESIDENT', 'STAFF', 'VENDOR', 'SYSTEM', 'PAYMENT_PROVIDER')),
    actor_user_id bigint REFERENCES user_account (id),
    action        text NOT NULL CHECK (action ~ '^[A-Z_]{3,64}$'),
    target_type   text NOT NULL CHECK (target_type IN ('RESERVATION', 'PAYMENT', 'REFUND', 'COLLECTION_RESULT', 'SETTLEMENT')),
    target_id     text NOT NULL CHECK (target_id <> ''),
    detail        jsonb NOT NULL DEFAULT '{}'::jsonb,
    -- 職員・業者の操作はログインした利用者を必ず残す。住民・自動処理・決済会社は利用者を持たない。
    CONSTRAINT audit_actor_user_matches_type CHECK ((actor_type IN ('STAFF', 'VENDOR')) = (actor_user_id IS NOT NULL))
);
CREATE INDEX audit_log_target_idx ON audit_log (target_type, target_id);

-- お金と監査の記録は消せない（行の削除も TRUNCATE も拒否する）。監査ログは書き換えも拒否する。
CREATE FUNCTION reject_record_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION '% on % is not allowed', TG_OP, TG_TABLE_NAME USING ERRCODE = 'insufficient_privilege';
END;
$$;

CREATE TRIGGER audit_log_append_only
    BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION reject_record_change();
CREATE TRIGGER audit_log_no_truncate
    BEFORE TRUNCATE ON audit_log
    FOR EACH STATEMENT EXECUTE FUNCTION reject_record_change();
CREATE TRIGGER payment_no_delete
    BEFORE DELETE ON payment
    FOR EACH ROW EXECUTE FUNCTION reject_record_change();
CREATE TRIGGER payment_no_truncate
    BEFORE TRUNCATE ON payment
    FOR EACH STATEMENT EXECUTE FUNCTION reject_record_change();
CREATE TRIGGER refund_no_delete
    BEFORE DELETE ON refund
    FOR EACH ROW EXECUTE FUNCTION reject_record_change();
CREATE TRIGGER refund_no_truncate
    BEFORE TRUNCATE ON refund
    FOR EACH STATEMENT EXECUTE FUNCTION reject_record_change();
CREATE TRIGGER payment_event_no_delete
    BEFORE DELETE ON payment_event
    FOR EACH ROW EXECUTE FUNCTION reject_record_change();
CREATE TRIGGER payment_event_no_truncate
    BEFORE TRUNCATE ON payment_event
    FOR EACH STATEMENT EXECUTE FUNCTION reject_record_change();
-- 明細と申込の合計・枠の件数は行単位のトリガで合わせているが、TRUNCATE では行単位のトリガが動かない。
-- 合計と明細・枠の件数が食い違わないよう、TRUNCATE そのものを拒否する（行の削除はトリガが整合を確かめる）。
CREATE TRIGGER reservation_item_no_truncate
    BEFORE TRUNCATE ON reservation_item
    FOR EACH STATEMENT EXECUTE FUNCTION reject_record_change();
CREATE TRIGGER reservation_no_truncate
    BEFORE TRUNCATE ON reservation
    FOR EACH STATEMENT EXECUTE FUNCTION reject_record_change();

-- ===== 日次集計（5.2・別紙3） =====
CREATE TABLE daily_settlement (
    settlement_date date NOT NULL,
    district_id     smallint NOT NULL REFERENCES district (id),
    payment_count   integer NOT NULL CHECK (payment_count >= 0),
    payment_yen     integer NOT NULL CHECK (payment_yen >= 0),
    refund_count    integer NOT NULL CHECK (refund_count >= 0),
    refund_yen      integer NOT NULL CHECK (refund_yen >= 0),
    net_yen         integer NOT NULL,
    generated_at    timestamptz NOT NULL,
    -- 同じ日・地区は 1 行だけ。再集計は置き換え（UPSERT）にして二重計上しない。
    PRIMARY KEY (settlement_date, district_id),
    CONSTRAINT settlement_net_is_difference CHECK (net_yen = payment_yen - refund_yen),
    CONSTRAINT settlement_zero_count_zero_yen CHECK (
        (payment_count = 0) = (payment_yen = 0) AND (refund_count = 0) = (refund_yen = 0))
);
