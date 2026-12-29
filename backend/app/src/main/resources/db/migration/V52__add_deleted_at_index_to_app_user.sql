-- 옵티마이저가 탈퇴하지 않은 회원 수를 바르게 추정하게 하는 인덱스.
-- 통계가 없으면 deleted_at IS NULL을 10%로 추정해, 당첨자 조회가 기간 조건 대신 app_user부터 조인한다.
-- 히스토그램으로도 풀리지만 자동으로 갱신되지 않고, 빈 테이블에서 만들면 추정이 더 나빠져 인덱스를 쓴다.
SET SESSION lock_wait_timeout = 10;

ALTER TABLE app_user
    ADD INDEX idx_app_user_deleted_at (deleted_at),
    ALGORITHM = INPLACE, LOCK = NONE;

SET SESSION lock_wait_timeout = DEFAULT;
