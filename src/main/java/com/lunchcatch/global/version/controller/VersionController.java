package com.lunchcatch.global.version.controller;

import com.lunchcatch.global.response.ResponseEnvelope;
import com.lunchcatch.global.version.dto.VersionResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/*
 * 배포 스모크가 부르는 경로다(#1411). 인증 없이 떠 있는 앱이 어느 커밋인지 돌려준다.
 * 스모크는 이 값이 배포한 SHA 와 같은지 보아, 앱이 떴는지와 새 버전인지를 함께 확인한다.
 * 예전에는 /v3/api-docs 를 찔렀는데, 서버마다 첫 요청에 API 문서를 만들어 부하 아래 10초를 넘겼고
 * 운영에서는 API 문서를 끄기로 했다. 이 경로는 DB 와 캐시를 읽지 않아 가볍다.
 */
@RestController
@Tag(name = "버전", description = "배포된 앱의 버전을 조회하는 API입니다.")
public class VersionController {

    private final String version;

    // 배포가 이미지 태그와 같은 커밋 SHA 를 APP_VERSION 으로 넘긴다. 로그와 지표의 version 과 같은 값이다
    public VersionController(@Value("${APP_VERSION:local}") String version) {
        this.version = version;
    }

    @GetMapping("/v1/version")
    @Operation(summary = "버전 조회", description = "배포된 커밋 SHA 를 돌려줍니다. 인증이 필요 없습니다.")
    public ResponseEnvelope<VersionResponse> getVersion() {
        return ResponseEnvelope.success(new VersionResponse(version));
    }
}
