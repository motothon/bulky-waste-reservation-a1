-- 職員 3 人と業者 2 社の初期アカウント（依頼書 2 章: 登録画面は作らずデータとして入れる）。
-- パスワードはリポジトリに置かない。password_hash は NULL（ログイン不可）で入れ、
-- アプリ起動時に環境変数 INITIAL_ACCOUNT_PASSWORD から設定する（InitialPasswordProvisioner）。
INSERT INTO user_account (login_id, display_name, role, vendor_id, created_at) VALUES
    ('staff01', '受付職員1', 'STAFF', NULL, TIMESTAMPTZ '2027-01-01 00:00:00+09'),
    ('staff02', '受付職員2', 'STAFF', NULL, TIMESTAMPTZ '2027-01-01 00:00:00+09'),
    ('staff03', '受付職員3', 'STAFF', NULL, TIMESTAMPTZ '2027-01-01 00:00:00+09'),
    ('vendor-east', '架空清掃', 'VENDOR', 1, TIMESTAMPTZ '2027-01-01 00:00:00+09'),
    ('vendor-west', '架空環境サービス', 'VENDOR', 2, TIMESTAMPTZ '2027-01-01 00:00:00+09');
