-- Backend database: một database, mỗi module một schema.
-- Bảng do Flyway của từng module tạo (từ M2); ở đây chỉ tạo schema rỗng.
CREATE SCHEMA IF NOT EXISTS user_org;
CREATE SCHEMA IF NOT EXISTS project;
CREATE SCHEMA IF NOT EXISTS connection;
CREATE SCHEMA IF NOT EXISTS notification;
