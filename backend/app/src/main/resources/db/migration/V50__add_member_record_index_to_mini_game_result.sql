-- 내 기록 조회의 전체 회원 집계를 커버링 인덱스로 처리한다.
-- GROUP BY (mini_game_type, user_id)와 순서가 같아야 임시 테이블 없이 묶는다. user_id를 앞에 두면 임시 테이블이 남는다.
SET SESSION lock_wait_timeout = 10;

ALTER TABLE mini_game_result
    ADD INDEX idx_mini_game_result_type_user_score (mini_game_type, user_id, score),
    ALGORITHM = INPLACE, LOCK = NONE;

SET SESSION lock_wait_timeout = DEFAULT;
