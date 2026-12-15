-- シフト管理システム 給料の計算（40_DB設計書 3.1・3.6・3.20）
ALTER TABLE users
  ADD COLUMN monthly_goal INT AFTER locked_until,
  ADD CONSTRAINT chk_users_monthly_goal CHECK (monthly_goal IS NULL OR monthly_goal BETWEEN 1 AND 9999999);

ALTER TABLE store_settings
  ADD COLUMN overtime_premium_percent INT NOT NULL DEFAULT 25 AFTER show_others_shifts,
  ADD COLUMN night_premium_percent    INT NOT NULL DEFAULT 25 AFTER overtime_premium_percent,
  ADD CONSTRAINT chk_store_overtime CHECK (overtime_premium_percent BETWEEN 25 AND 100),
  ADD CONSTRAINT chk_store_night    CHECK (night_premium_percent BETWEEN 25 AND 100);

CREATE TABLE staff_wages (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id     BIGINT NOT NULL,
  start_date  DATE NOT NULL,
  end_date    DATE,
  hourly_wage INT NOT NULL,
  created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  INDEX idx_wage_user (user_id, start_date),
  FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
  CHECK (end_date IS NULL OR start_date <= end_date),
  CHECK (hourly_wage BETWEEN 1 AND 99999)
);
