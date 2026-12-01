INSERT INTO heron_production_lane (biz_type, create_time, update_time)
VALUES ('vibe_video', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3))
ON DUPLICATE KEY UPDATE biz_type = 'vibe_video';
