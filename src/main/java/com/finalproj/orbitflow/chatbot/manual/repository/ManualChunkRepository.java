package com.finalproj.orbitflow.chatbot.manual.repository;

import com.finalproj.orbitflow.chatbot.manual.entity.ManualChunk;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

/**
 * 매뉴얼 청크 원문 저장소. 조회·삭제는 항상 회사 ID 조건을 함께 건다(회사 간 데이터 분리).
 *
 * @author : rlagkdus
 * @filename : ManualChunkRepository
 * @since : 2026. 11. 29.
 */
@Repository
public interface ManualChunkRepository extends JpaRepository<ManualChunk, Long> {

    List<ManualChunk> findByCompanyIdAndFileIdInOrderByFileIdAscChunkIndexAsc(Long companyId, Collection<Long> fileIds);

    long countByCompanyIdAndFileId(Long companyId, Long fileId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from ManualChunk c where c.companyId = :companyId and c.fileId = :fileId")
    int deleteByCompanyIdAndFileId(@Param("companyId") Long companyId, @Param("fileId") Long fileId);
}
