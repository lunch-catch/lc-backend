package com.lunchcatch.global.version.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.lunchcatch.global.response.ResponseEnvelope;
import com.lunchcatch.global.version.dto.VersionResponse;
import org.junit.jupiter.api.Test;

class VersionControllerTest {

    @Test
    void 배포가_넘긴_커밋을_성공_봉투에_담아_돌려준다() {
        VersionController controller = new VersionController("7f8df49b7556091972c4ce84606f8ddff1fb8f59");

        ResponseEnvelope<VersionResponse> response = controller.getVersion();

        assertThat(response.code()).isEqualTo("SUCCESS");
        assertThat(response.data().version()).isEqualTo("7f8df49b7556091972c4ce84606f8ddff1fb8f59");
    }
}
