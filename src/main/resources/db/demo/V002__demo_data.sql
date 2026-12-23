INSERT INTO app_user (id, username, password_hash, display_name, role) VALUES
    (1, 'visitor', '$2y$10$WP3v/TN2ALQpBt7LFFKJPuoUxCNPi6tQn0yHOnYbpW3puE71L2o62', '体验用户', 'USER'),
    (2, 'merchant', '$2y$10$WP3v/TN2ALQpBt7LFFKJPuoUxCNPi6tQn0yHOnYbpW3puE71L2o62', '林间咖啡店主', 'MERCHANT'),
    (3, 'bookshop', '$2y$10$WP3v/TN2ALQpBt7LFFKJPuoUxCNPi6tQn0yHOnYbpW3puE71L2o62', '纸间书舍店主', 'MERCHANT');

INSERT INTO shop (id, merchant_id, name, category, address, business_hours, description) VALUES
    (1, 2, '林间咖啡', '咖啡茶饮', '梧桐路 16 号', '09:30–20:00', '街角的手冲咖啡店。提供浅烘单品、鲜奶咖啡和每日出炉的司康。'),
    (2, 3, '纸间书舍', '城市休闲', '莲花巷 7 号', '10:00–21:00', '独立书店，收藏城市写作、艺术画册和小出版社的新书。'),
    (3, 3, '小满食堂', '餐厅小馆', '柳岸路 28 号', '11:00–14:00 / 17:00–21:00', '以当季食材做家常小菜，午间供应双人套餐。'),
    (4, 2, '枝上茶室', '咖啡茶饮', '石桥街 42 号', '11:00–20:30', '可预约茶席，常设白茶、乌龙和时令茶点。');

INSERT INTO voucher (shop_id, title, discount_cents, minimum_spend_cents, stock, starts_at, ends_at) VALUES
    (1, '午后咖啡立减券', 1000, 3800, 60, '2025-01-01 00:00:00', '2035-01-01 00:00:00'),
    (3, '双人套餐优惠券', 2000, 10000, 30, '2025-01-01 00:00:00', '2035-01-01 00:00:00');
