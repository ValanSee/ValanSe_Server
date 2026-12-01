package com.valanse.valanse.domain.enums;

/**
 * 주간 콘텐츠 시드 실행 행이 담당하는 콘텐츠 종류입니다.
 * 한 실행 행은 게시글 또는 댓글 하나만 담당하며, 둘이 같은 행에 묶이지 않습니다.
 */
public enum ContentSeedExecutionType {
    POST,
    COMMENT
}
