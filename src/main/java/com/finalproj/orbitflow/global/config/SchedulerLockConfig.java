package com.finalproj.orbitflow.global.config;

import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/**
 * 스케줄러 분산 락(ShedLock) 설정.
 *
 * 서버가 여러 대일 때 같은 @Scheduled 배치가 동시에 실행되지 않도록
 * MySQL의 shedlock 테이블(sql/shedlock.sql)로 락을 잡는다.
 * 락 시각은 DB 시간(usingDbTime) 기준이라 서버 간 시계 오차의 영향을 받지 않는다.
 *
 * defaultLockAtMostFor는 @SchedulerLock에 lockAtMostFor를 지정하지 않은 경우의 기본값이다.
 */
@Configuration
@EnableSchedulerLock(defaultLockAtMostFor = "PT30M")
public class SchedulerLockConfig {

    @Bean
    public LockProvider lockProvider(DataSource dataSource) {
        return new JdbcTemplateLockProvider(
                JdbcTemplateLockProvider.Configuration.builder()
                        .withJdbcTemplate(new JdbcTemplate(dataSource))
                        .usingDbTime()
                        .build()
        );
    }
}
