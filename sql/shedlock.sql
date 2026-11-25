-- 스케줄러 분산 락 (ShedLock) 테이블 - 기존 DB에 한 번 실행
-- sql/create.sql 에도 동일한 정의가 있습니다.
use orbitflow;

CREATE TABLE IF NOT EXISTS shedlock
(
    name       VARCHAR(64)  NOT NULL COMMENT '락 이름 (@SchedulerLock name)',
    lock_until TIMESTAMP(3) NOT NULL COMMENT '락 만료 시각',
    locked_at  TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '락 획득 시각',
    locked_by  VARCHAR(255) NOT NULL COMMENT '락을 잡은 서버(hostname)',
    PRIMARY KEY (name)
) ENGINE = InnoDB;
