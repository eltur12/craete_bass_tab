package com.basstab.dto;

import lombok.Data;

@Data
public class ScoreRequest {
    /** 악보 코드 텍스트 */
    private String score = "[\nR4 | R8 | 4,4,16_3,4,8\n]";
    /** 제목 */
    private String title = "Bass Tab";
}
