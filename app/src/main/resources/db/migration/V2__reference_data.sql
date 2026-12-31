-- 別紙1: 地区・町名・収集曜日・業者・祝日、別紙2: 品目と手数料。

INSERT INTO vendor (id, name) VALUES
    (1, '架空清掃'),
    (2, '架空環境サービス');

INSERT INTO district (id, code, name, vendor_id) VALUES
    (1, 'EAST', '東', 1),
    (2, 'WEST', '西', 2);

-- 東: 火曜・金曜、西: 月曜・木曜（ISO 曜日番号 1=月）
INSERT INTO district_collection_weekday (district_id, iso_weekday) VALUES
    (1, 2), (1, 5),
    (2, 1), (2, 4);

INSERT INTO town (id, name, district_id) VALUES
    (1, '朝日町', 1),
    (2, '泉町', 1),
    (3, '梅園町', 1),
    (4, '大手町', 1),
    (5, '川上町', 2),
    (6, '桜台', 2),
    (7, '杉並木町', 2),
    (8, '高砂町', 2);

INSERT INTO holiday (holiday_date, name) VALUES
    (DATE '2027-04-29', '昭和の日'),
    (DATE '2027-05-03', '憲法記念日'),
    (DATE '2027-05-04', 'みどりの日'),
    (DATE '2027-05-05', 'こどもの日'),
    (DATE '2027-07-19', '海の日'),
    (DATE '2027-08-11', '山の日'),
    (DATE '2027-09-20', '敬老の日'),
    (DATE '2027-09-23', '秋分の日');

INSERT INTO item (id, name, accepted, fee_yen) VALUES
    (1,  'いす', true, 400),
    (2,  '座いす', true, 400),
    (3,  'ふとん', true, 400),
    (4,  '毛布', true, 400),
    (5,  '電気ストーブ', true, 400),
    (6,  '掃除機', true, 400),
    (7,  '炊飯器', true, 400),
    (8,  'ゴルフバッグ', true, 400),
    (9,  'カーペット', true, 800),
    (10, '自転車', true, 800),
    (11, 'テーブル（一番長い辺が1m未満）', true, 800),
    (12, '本棚（高さ1m未満）', true, 800),
    (13, 'ソファ（1人用）', true, 800),
    (14, 'テーブル（一番長い辺が1m以上）', true, 1200),
    (15, '本棚（高さ1m以上）', true, 1200),
    (16, 'たんす', true, 1200),
    (17, 'ベッドの枠', true, 1200),
    (18, 'マットレス', true, 1200),
    (19, '食器棚', true, 2000),
    (20, 'ソファ（2人以上）', true, 2000),
    -- 法律で別の出し方が決まっているため受け付けない（別紙2）。申込明細からは参照できない。
    (91, 'テレビ', false, NULL),
    (92, 'エアコン', false, NULL),
    (93, '冷蔵庫', false, NULL),
    (94, '洗濯機', false, NULL);

-- 試行期間（最初の収集日 2027-04-06 〜 最後の収集日 2027-09-30）の収集日ごとの枠。
-- 収集は祝日にも行う（依頼書 4.3）ため、祝日は除かない。
INSERT INTO collection_slot (district_id, collection_date)
SELECT w.district_id, d::date
  FROM generate_series(DATE '2027-04-06', DATE '2027-09-30', INTERVAL '1 day') AS d
  JOIN district_collection_weekday w ON w.iso_weekday = extract(isodow FROM d)
 ORDER BY 2, 1;
