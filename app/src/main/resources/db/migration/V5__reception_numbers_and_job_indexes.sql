-- PR #2: 受付番号の連番と、夜や数十秒ごとに動く処理が探す行の索引。

-- 受付番号は電話で読み上げるので短い連番にする（BW000001 の形）。確認画面の URL は別の乱数トークンで守る（6 章）。
CREATE SEQUENCE reception_no_seq START WITH 1 MINVALUE 1 MAXVALUE 999999 NO CYCLE;

-- 仮押さえの期限切れを探す（Q-1・Q-3）。
CREATE INDEX reservation_hold_due_idx ON reservation (hold_expires_at) WHERE status = 'PENDING_PAYMENT';

-- 返事を確かめられていない返金を探して送り直す（Q-6）。
CREATE INDEX refund_requested_idx ON refund (requested_at) WHERE status = 'REQUESTED';

-- 夜の集計が 1 日分の入金・返金を探す（5.2、日付の軸は verified_at）。
CREATE INDEX payment_verified_idx ON payment (verified_at) WHERE status = 'SUCCEEDED';
CREATE INDEX refund_verified_idx ON refund (verified_at) WHERE status = 'SUCCEEDED';
