-- V50의 (user_id, mini_game_type, score)가 앞 두 컬럼으로 같은 조회를 처리하므로 중복 인덱스를 지운다.
SET SESSION lock_wait_timeout = 10;

ALTER TABLE mini_game_result
    DROP INDEX idx_mini_game_result_user_type,
    ALGORITHM = INPLACE, LOCK = NONE;

SET SESSION lock_wait_timeout = DEFAULT;
