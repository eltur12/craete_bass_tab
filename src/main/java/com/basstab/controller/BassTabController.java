package com.basstab.controller;

import com.basstab.dto.ScoreRequest;
import com.basstab.service.BassTabService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/**
 * Bass Tab REST API 컨트롤러
 *
 * POST /api/tab/pdf   → PDF 파일 다운로드
 * POST /api/tab/png   → PNG 이미지 반환 (첫 페이지)
 * GET  /api/tab/info  → 마디 수 조회
 */
@Slf4j
@RestController
@RequestMapping("/api/tab")
@RequiredArgsConstructor
public class BassTabController {

    private final BassTabService bassTabService;

    /**
     * 악보 코드를 PDF로 생성하여 반환.
     * <p>예시 요청:</p>
     * <pre>
     * POST /api/tab/pdf
     * Content-Type: application/json
     *
     * {
     *   "score": "[ R4 | 4,4,8_3,4,16 ]",
     *   "title": "My Bass Line"
     * }
     * </pre>
     */
    @PostMapping("/pdf")
    public ResponseEntity<byte[]> generatePdf(@RequestBody ScoreRequest request) {
        log.info("PDF 생성 요청 - title={}", request.getTitle());
        try {
            byte[] pdf = bassTabService.generatePdf(request.getScore(), request.getTitle());
            String filename = sanitizeFilename(request.getTitle()) + ".pdf";
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_PDF)
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"" + filename + "\"")
                    .body(pdf);
        } catch (Exception e) {
            log.error("PDF 생성 실패", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    /**
     * 악보 코드를 PNG 이미지(첫 페이지)로 반환.
     * <p>예시 요청:</p>
     * <pre>
     * POST /api/tab/png
     * Content-Type: application/json
     *
     * {
     *   "score": "[ R4 | 4,4,8_3,4,16 ]",
     *   "title": "My Bass Line"
     * }
     * </pre>
     */
    @PostMapping("/png")
    public ResponseEntity<byte[]> generatePng(@RequestBody ScoreRequest request) {
        log.info("PNG 생성 요청 - title={}", request.getTitle());
        try {
            byte[] png = bassTabService.generatePng(request.getScore(), request.getTitle());
            return ResponseEntity.ok()
                    .contentType(MediaType.IMAGE_PNG)
                    .body(png);
        } catch (Exception e) {
            log.error("PNG 생성 실패", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    /**
     * 특정 페이지 PNG 반환 (0-indexed).
     */
    @PostMapping("/png/{page}")
    public ResponseEntity<byte[]> generatePngPage(
            @PathVariable int page,
            @RequestBody ScoreRequest request) {
        log.info("PNG[{}] 생성 요청 - title={}", page, request.getTitle());
        try {
            byte[] png = bassTabService.generatePng(request.getScore(), request.getTitle(), page);
            return ResponseEntity.ok()
                    .contentType(MediaType.IMAGE_PNG)
                    .body(png);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        } catch (Exception e) {
            log.error("PNG 생성 실패", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    /**
     * 행 수 조회 (자동 스크롤용).
     */
    @PostMapping("/row/count")
    public ResponseEntity<RowCountResponse> getRowCount(@RequestBody ScoreRequest request) {
        try {
            int rowCount = bassTabService.countRows(request.getScore());
            return ResponseEntity.ok(new RowCountResponse(rowCount));
        } catch (Exception e) {
            log.error("파싱 실패", e);
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
        }
    }

    /**
     * 특정 행 PNG 반환 (0-indexed, 자동 스크롤용).
     */
    @PostMapping("/row/{rowIndex}")
    public ResponseEntity<byte[]> generateRowPng(
            @PathVariable int rowIndex,
            @RequestBody ScoreRequest request) {
        log.info("Row PNG[{}] 생성 요청 - title={}", rowIndex, request.getTitle());
        try {
            byte[] png = bassTabService.generateRowPng(request.getScore(), request.getTitle(), rowIndex);
            return ResponseEntity.ok()
                    .contentType(MediaType.IMAGE_PNG)
                    .body(png);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        } catch (Exception e) {
            log.error("Row PNG 생성 실패", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    /**
     * 마디 수 조회 (파싱 결과만 확인할 때).
     */
    @PostMapping("/info")
    public ResponseEntity<ScoreInfoResponse> getInfo(@RequestBody ScoreRequest request) {
        try {
            int measures = bassTabService.countMeasures(request.getScore());
            return ResponseEntity.ok(new ScoreInfoResponse(measures));
        } catch (Exception e) {
            log.error("파싱 실패", e);
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
        }
    }

    /** 헬스체크 */
    @GetMapping("/health")
    public ResponseEntity<String> health() {
        return ResponseEntity.ok("Bass Tab Service OK");
    }

    // ── 내부 DTO ──
    record ScoreInfoResponse(int measureCount) {}
    record RowCountResponse(int rowCount) {}

    private String sanitizeFilename(String name) {
        return name.replaceAll("[^a-zA-Z0-9가-힣_\\-]", "_");
    }
}
