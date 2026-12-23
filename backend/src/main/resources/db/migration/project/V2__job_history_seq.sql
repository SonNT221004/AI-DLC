-- Thứ tự ghi nhật ký job. Không sắp theo `at`: đồng hồ máy (ví dụ VM Docker Desktop/WSL2) có thể nhảy lùi.
ALTER TABLE job_history ADD COLUMN seq bigserial;
CREATE INDEX job_history_job_seq_idx ON job_history (job_id, seq);
