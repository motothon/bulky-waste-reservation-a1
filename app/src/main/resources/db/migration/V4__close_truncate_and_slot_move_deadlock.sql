-- V1 の 2 つの抜け道を塞ぐ（PR #1 の 3 体目の敵対レビューで実行して示された）。V1 は適用済みの環境があり得るので書き換えない。

-- 1) 別の枠へ移すときは、2 つの枠の行を決まった順（地区・日付）で先にロックする。
--    逆向きに移す 2 つの取引が互いの枠を待ってデッドロック（40P01）するのを防ぐ。
--    FOR UPDATE だと外部キーの確認（FOR KEY SHARE）とぶつかるので、件数の更新と同じ強さ（NO KEY UPDATE）にする。
CREATE OR REPLACE FUNCTION track_slot_usage() RETURNS trigger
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

-- 2) 明細と申込の合計・枠の件数は行単位のトリガで合わせているが、TRUNCATE では行単位のトリガが動かない。
--    合計と明細・枠の件数が食い違わないよう、TRUNCATE そのものを拒否する（行の削除はトリガが整合を確かめる）。
CREATE TRIGGER reservation_item_no_truncate
    BEFORE TRUNCATE ON reservation_item
    FOR EACH STATEMENT EXECUTE FUNCTION reject_record_change();
CREATE TRIGGER reservation_no_truncate
    BEFORE TRUNCATE ON reservation
    FOR EACH STATEMENT EXECUTE FUNCTION reject_record_change();
