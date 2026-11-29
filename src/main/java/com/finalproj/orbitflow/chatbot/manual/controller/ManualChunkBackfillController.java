package com.finalproj.orbitflow.chatbot.manual.controller;

import com.finalproj.orbitflow.chatbot.manual.service.ManualChunkBackfillService;
import com.finalproj.orbitflow.global.common.ResponseDto;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 기존 매뉴얼의 키워드 검색용 청크 원문 백필(1회성 운영 작업). 모든 회사가 대상이므로 서비스 관리자(TEAM_ORBIT)만 실행한다.
 * 기본값은 dryRun=true(비교만 하고 저장하지 않음)이며, 결과를 확인한 뒤 dryRun=false 로 다시 호출한다.
 *
 * @author : rlagkdus
 * @filename : ManualChunkBackfillController
 * @since : 2026. 11. 29.
 */
@RestController
@RequestMapping("/api/system/manual-chunks")
@RequiredArgsConstructor
@PreAuthorize("hasRole('TEAM_ORBIT')")
public class ManualChunkBackfillController {

    private final ManualChunkBackfillService backfillService;

    @PostMapping("/backfill")
    public ResponseEntity<ResponseDto<ManualChunkBackfillService.Result>> backfill(
            @RequestParam(defaultValue = "true") boolean dryRun) {
        ManualChunkBackfillService.Result result = backfillService.backfill(dryRun);
        return ResponseEntity.ok(new ResponseDto<>(HttpStatus.OK,
                dryRun ? "매뉴얼 청크 백필 점검 완료(저장 안 함)" : "매뉴얼 청크 백필 완료", result));
    }
}
