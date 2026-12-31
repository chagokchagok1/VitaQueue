package com.example.productservice.service;

import com.example.productservice.cache.StockCacheClient;
import com.example.productservice.controller.ProductWriteController;
import com.example.productservice.exception.GlobalControllerAdvice;
import com.example.productservice.jpa.ProductEntity;
import com.example.productservice.jpa.ProductRepository;
import com.example.productservice.jpa.ProductStockRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProductOpenTimeTest {

    static final Instant OPEN = Instant.parse("2027-01-01T01:30:00Z");

    ProductRepository productRepository = mock(ProductRepository.class);
    MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new ProductWriteController(
                    new ProductWriteService(productRepository, mock(ProductStockRepository.class), mock(StockCacheClient.class))))
            .setControllerAdvice(new GlobalControllerAdvice()).build();

    @BeforeEach
    void setUp() {
        when(productRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    @DisplayName("선착순 상품은 오픈 시각 정각부터 열리고, 일반 상품은 항상 열려 있다")
    void opensExactlyAtStartAt() {
        ProductEntity flashSale = ProductEntity.builder().isFlashSale(true).startAt(OPEN).build();

        assertThat(flashSale.isOpenAt(OPEN.minusMillis(1))).isFalse();
        assertThat(flashSale.isOpenAt(OPEN)).isTrue();
        assertThat(ProductEntity.builder().isFlashSale(true).build().isOpenAt(OPEN)).isFalse();
        assertThat(ProductEntity.builder().isFlashSale(false).build().isOpenAt(OPEN)).isTrue();
    }

    @Test
    @DisplayName("한국 시각으로 등록해도 같은 순간으로 저장한다")
    void storesSameInstantRegardlessOfOffset() throws Exception {
        TransactionSynchronizationManager.initSynchronization();
        try {
            register(true, "\"2027-01-01T10:30:00+09:00\"").andExpect(status().isOk());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        ArgumentCaptor<ProductEntity> saved = ArgumentCaptor.forClass(ProductEntity.class);
        verify(productRepository).save(saved.capture());
        assertThat(saved.getValue().getStartAt()).isEqualTo(OPEN);
    }

    @Test
    @DisplayName("오픈 시각이 빠졌거나, 일반 상품에 있거나, 시간대가 없으면 400으로 거절한다")
    void rejectsInvalidStartAt() throws Exception {
        register(true, "null").andExpect(status().isBadRequest()).andExpect(jsonPath("$.resultCode").value("INVALID_START_AT"));
        register(false, "\"2027-01-01T10:30:00+09:00\"").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.resultCode").value("INVALID_START_AT"));
        register(true, "\"2027-01-01T10:30:00\"").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.resultCode").value("INVALID_REQUEST_BODY"));

        verify(productRepository, never()).save(any());
    }

    private org.springframework.test.web.servlet.ResultActions register(boolean flashSale, String startAt) throws Exception {
        String body = """
                {"name":"상품","price":1000,"descript":"설명","category":"test","stock":10,"isFlashSale":%s,"startAt":%s}
                """.formatted(flashSale, startAt);
        return mockMvc.perform(post("/products/post").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("X-User-Id", "1").header("X-User-Role", "ROLE_ADMIN"));
    }
}
