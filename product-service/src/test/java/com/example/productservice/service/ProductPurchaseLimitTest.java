package com.example.productservice.service;

import com.example.productservice.cache.StockCacheClient;
import com.example.productservice.controller.ProductWriteController;
import com.example.productservice.exception.GlobalControllerAdvice;
import com.example.productservice.jpa.ProductEntity;
import com.example.productservice.jpa.ProductRepository;
import com.example.productservice.jpa.ProductStockRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProductPurchaseLimitTest {

    ProductRepository productRepository = mock(ProductRepository.class);
    StockCacheClient stockCacheClient = mock(StockCacheClient.class);
    MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new ProductWriteController(
                    new ProductWriteService(productRepository, mock(ProductStockRepository.class), stockCacheClient)))
            .setControllerAdvice(new GlobalControllerAdvice()).build();

    @BeforeEach
    void setUp() {
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void tearDown() {
        TransactionSynchronizationManager.clearSynchronization();
    }

    @Test
    @DisplayName("관리자가 바꾼 구매 제한은 DB 커밋 뒤에 Redis에도 반영한다")
    void updatesRedisAfterCommit() throws Exception {
        ProductEntity product = givenProduct(true);

        update(2, "ROLE_ADMIN").andExpect(status().isOk());
        assertThat(product.getPurchaseLimit()).isEqualTo(2);
        verifyNoInteractions(stockCacheClient);

        TransactionSynchronizationUtils.triggerAfterCommit();
        verify(stockCacheClient).updatePurchaseLimit(1L, 2);
    }

    @Test
    @DisplayName("1보다 작은 값, 일반 상품, 관리자가 아닌 사용자의 변경은 거절한다")
    void rejectsInvalidChange() throws Exception {
        givenProduct(true);
        update(0, "ROLE_ADMIN").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.resultCode").value("INVALID_PURCHASE_LIMIT"));
        update(2, "ROLE_USER").andExpect(jsonPath("$.resultCode").value("INVALID_PERMISSION"));

        ProductEntity normal = givenProduct(false);
        update(2, "ROLE_ADMIN").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.resultCode").value("INVALID_PURCHASE_LIMIT"));
        assertThat(normal.getPurchaseLimit()).isNull();
    }

    private ProductEntity givenProduct(boolean flashSale) {
        ProductEntity product = ProductEntity.builder().id(1L).userId(1L).isFlashSale(flashSale).build();
        when(productRepository.findById(1L)).thenReturn(Optional.of(product));
        return product;
    }

    private ResultActions update(int limit, String role) throws Exception {
        return mockMvc.perform(patch("/products/1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"purchaseLimit\":%d}".formatted(limit)).header("X-User-Id", "1").header("X-User-Role", role));
    }
}
