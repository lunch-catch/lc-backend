package com.lunchcatch.global.version.dto;

import io.swagger.v3.oas.annotations.media.Schema;

public record VersionResponse(
        @Schema(description = "배포된 커밋 SHA 입니다. 배포가 넘기지 않았으면 local 입니다.", example = "7f8df49b7556091972c4ce84606f8ddff1fb8f59")
        String version
) {
}
