package com.example.orderservice.client;

import com.example.orderservice.exception.ErrorCode;
import com.example.orderservice.exception.VitaQueueException;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import feign.Request;
import feign.Response;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FeignErrorDecoderTest {

    private final FeignErrorDecoder decoder = new FeignErrorDecoder(new ObjectMapper());

    @Test
    @DisplayName("4xx 응답은 본문의 resultCode에 맞는 비즈니스 예외로 바뀐다")
    void clientError_becomesBusinessException() {
        Exception e = decoder.decode("m", response(409, "{\"resultCode\":\"STOCK_NOT_ENOUGH\",\"result\":null}"));

        assertThat(e).isInstanceOf(VitaQueueException.class);
        assertThat(((VitaQueueException) e).getErrorCode()).isEqualTo(ErrorCode.STOCK_NOT_ENOUGH);
    }

    @Test
    @DisplayName("모르는 resultCode의 4xx는 UPSTREAM_BAD_REQUEST가 된다")
    void unknownClientError_becomesUpstreamBadRequest() {
        Exception e = decoder.decode("m", response(400, "not json"));

        assertThat(((VitaQueueException) e).getErrorCode()).isEqualTo(ErrorCode.UPSTREAM_BAD_REQUEST);
    }

    @Test
    @DisplayName("5xx 응답은 장애로 취급되도록 FeignException 그대로 둔다")
    void serverError_staysFeignException() {
        Exception e = decoder.decode("m", response(500, "{}"));

        assertThat(e).isInstanceOf(FeignException.FeignServerException.class);
    }

    private static Response response(int status, String body) {
        Request request = Request.create(Request.HttpMethod.POST, "/1/decrease-stock", Map.of(), null,
                StandardCharsets.UTF_8, null);
        return Response.builder().status(status).reason("r").request(request).headers(Map.of())
                .body(body, StandardCharsets.UTF_8).build();
    }
}
