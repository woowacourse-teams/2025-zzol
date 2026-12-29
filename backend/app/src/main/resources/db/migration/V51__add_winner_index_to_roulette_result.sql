-- 홈 대시보드의 이달의 당첨자, 최저 확률 당첨자 조회를 커버링 인덱스로 처리한다.
SET SESSION lock_wait_timeout = 10;

ALTER TABLE roulette_result
    ADD INDEX idx_roulette_result_created_winner (created_at, winner_id, winner_probability),
    ALGORITHM = INPLACE, LOCK = NONE;

SET SESSION lock_wait_timeout = DEFAULT;
