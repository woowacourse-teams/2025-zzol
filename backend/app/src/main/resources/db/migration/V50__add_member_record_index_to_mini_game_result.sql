-- 내 기록 조회의 전체 회원 집계를 커버링 인덱스로 처리한다.
-- GROUP BY (mini_game_type, user_id)와 순서가 같아야 임시 테이블 없이 묶는다. user_id를 앞에 두면 임시 테이블이 남는다.
--
-- 큰 테이블이라 인덱스 생성이 배포 readiness 제한(150초)에 걸릴 수 있다(postmortem 0005).
-- 배포 전에 같은 ALTER로 미리 만들어 두면 여기서는 건너뛴다.
SET SESSION lock_wait_timeout = 10;

SET @ddl = IF(
    EXISTS (
        SELECT 1 FROM information_schema.statistics
         WHERE table_schema = DATABASE()
           AND table_name = 'mini_game_result'
           AND index_name = 'idx_mini_game_result_type_user_score'
    ),
    'DO 0',
    'ALTER TABLE mini_game_result ADD INDEX idx_mini_game_result_type_user_score (mini_game_type, user_id, score), ALGORITHM = INPLACE, LOCK = NONE'
);
PREPARE add_index FROM @ddl;
EXECUTE add_index;
DEALLOCATE PREPARE add_index;

SET SESSION lock_wait_timeout = DEFAULT;
