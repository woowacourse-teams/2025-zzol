-- 내 기록 조회의 전체 회원 집계를 커버링 인덱스로 처리한다.
-- GROUP BY (user_id, mini_game_type)과 순서가 같아 임시 테이블 없이 묶고, score까지 담아 테이블을 다시 읽지 않는다.
-- 기존 idx_mini_game_result_user_type (user_id, mini_game_type)을 포함하므로 V51에서 기존 인덱스를 지운다.
--
-- 큰 테이블이라 인덱스 생성이 배포 readiness 제한(150초)에 걸릴 수 있다(postmortem 0005).
-- 배포 전에 같은 ALTER로 미리 만들어 두면 여기서는 건너뛴다.
SET SESSION lock_wait_timeout = 10;

SET @ddl = IF(
    EXISTS (
        SELECT 1 FROM information_schema.statistics
         WHERE table_schema = DATABASE()
           AND table_name = 'mini_game_result'
           AND index_name = 'idx_mini_game_result_user_type_score'
    ),
    'DO 0',
    'ALTER TABLE mini_game_result ADD INDEX idx_mini_game_result_user_type_score (user_id, mini_game_type, score), ALGORITHM = INPLACE, LOCK = NONE'
);
PREPARE add_index FROM @ddl;
EXECUTE add_index;
DEALLOCATE PREPARE add_index;

SET SESSION lock_wait_timeout = DEFAULT;
