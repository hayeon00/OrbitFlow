package com.finalproj.orbitflow.chatbot.manual.repository;

import com.finalproj.orbitflow.chatbot.manual.entity.ManualChunk;
import com.finalproj.orbitflow.global.config.QuerydslConfig;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@Testcontainers
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(QuerydslConfig.class)
@DisplayName("ManualChunkRepository - 키워드 검색용 청크 저장·조회·회사 분리")
class ManualChunkRepositoryTest {

    @Container
    static final MySQLContainer MYSQL =
            new MySQLContainer("mysql:8.0.36")
                    .withDatabaseName("orbitflow_test")
                    .withUsername("test")
                    .withPassword("test");

    @DynamicPropertySource
    static void configureMySql(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
    }

    private static final Long COMPANY_A = 1L;
    private static final Long COMPANY_B = 2L;

    @Autowired
    private ManualChunkRepository repository;

    @Autowired
    private EntityManager entityManager;

    private ManualChunk chunk(Long companyId, Long fileId, int index, String content) {
        return ManualChunk.builder().companyId(companyId).categoryId(10L).fileId(fileId)
                .chunkIndex(index).content(content).build();
    }

    @BeforeEach
    void setUp() {
        repository.saveAll(List.of(
                chunk(COMPANY_A, 101L, 1, "A 회사 파일101 두 번째"),
                chunk(COMPANY_A, 101L, 0, "A 회사 파일101 첫 번째"),
                chunk(COMPANY_A, 102L, 0, "A 회사 파일102"),
                chunk(COMPANY_B, 201L, 0, "B 회사 파일201")));
        repository.flush();
        entityManager.clear();
    }

    @Test
    void 회사와_파일_목록으로_조회하면_파일_청크_순서대로_돌려준다() {
        List<ManualChunk> rows = repository.findByCompanyIdAndFileIdInOrderByFileIdAscChunkIndexAsc(COMPANY_A, List.of(102L, 101L));

        assertThat(rows).extracting(ManualChunk::getContent)
                .containsExactly("A 회사 파일101 첫 번째", "A 회사 파일101 두 번째", "A 회사 파일102");
        assertThat(rows).allSatisfy(r -> assertThat(r.getCreatedAt()).isNotNull());
    }

    @Test
    void 다른_회사의_파일ID를_넣어도_조회되지_않는다() {
        assertThat(repository.findByCompanyIdAndFileIdInOrderByFileIdAscChunkIndexAsc(COMPANY_A, List.of(201L))).isEmpty();
        assertThat(repository.countByCompanyIdAndFileId(COMPANY_A, 201L)).isZero();
        assertThat(repository.countByCompanyIdAndFileId(COMPANY_A, 101L)).isEqualTo(2);
    }

    @Test
    void 삭제는_해당_회사의_해당_파일만_지운다() {
        assertThat(repository.deleteByCompanyIdAndFileId(COMPANY_B, 101L)).isZero();
        assertThat(repository.deleteByCompanyIdAndFileId(COMPANY_A, 101L)).isEqualTo(2);

        assertThat(repository.countByCompanyIdAndFileId(COMPANY_A, 101L)).isZero();
        assertThat(repository.countByCompanyIdAndFileId(COMPANY_A, 102L)).isEqualTo(1);
        assertThat(repository.countByCompanyIdAndFileId(COMPANY_B, 201L)).isEqualTo(1);
    }

    @Test
    void 같은_파일의_같은_index는_두_번_저장할_수_없다() {
        assertThatThrownBy(() -> repository.saveAndFlush(chunk(COMPANY_A, 101L, 0, "중복")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
