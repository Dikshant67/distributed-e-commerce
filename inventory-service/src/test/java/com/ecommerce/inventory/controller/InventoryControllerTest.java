package com.ecommerce.inventory.controller;

import com.ecommerce.inventory.dto.InventoryReservationRequest;
import com.ecommerce.inventory.dto.InventoryResponse;
import com.ecommerce.inventory.exception.GlobalExceptionHandler;
import com.ecommerce.inventory.exception.InventoryNotFoundException;
import com.ecommerce.inventory.service.InventoryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.server.ResponseStatusException;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class InventoryControllerTest {

    private MockMvc mockMvc;

    @Mock
    private InventoryService inventoryService;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();

        mockMvc = MockMvcBuilders.standaloneSetup(new InventoryController(inventoryService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @Test
    void isInStock_returnsInventoryResponse() throws Exception {
        when(inventoryService.checkInventory("IPHONE-15"))
                .thenReturn(new InventoryResponse("IPHONE-15", true, 10));

        mockMvc.perform(get("/api/inventory/IPHONE-15"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.skuCode").value("IPHONE-15"))
                .andExpect(jsonPath("$.inStock").value(true))
                .andExpect(jsonPath("$.availableQuantity").value(10));
    }

    @Test
    void isInStock_returnsNotFoundWhenSkuMissing() throws Exception {
        when(inventoryService.checkInventory("MISSING"))
                .thenThrow(new InventoryNotFoundException("MISSING"));

        mockMvc.perform(get("/api/inventory/MISSING"))
                .andExpect(status().isNotFound());
    }

    @Test
    void addInventory_returnsCreated() throws Exception {
        mockMvc.perform(post("/api/inventory")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "skuCode": "IPHONE-15",
                                  "quantity": 10
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(content().string("Inventory added successfully"));

        verify(inventoryService).addInventory(any());
    }

    @Test
    void reserveInventory_returnsOkWhenValid() throws Exception {
        mockMvc.perform(post("/api/inventory/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "orderId": "ORD-101",
                                  "skuCode": "IPHONE-15",
                                  "quantity": 2
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Inventory reserved successfully"))
                .andExpect(jsonPath("$.orderId").value("ORD-101"));

        verify(inventoryService).reserveInventory(
                new InventoryReservationRequest("ORD-101", "IPHONE-15", 2));
    }

    @Test
    void reserveInventory_returnsBadRequestWhenInvalidPayload() throws Exception {
        mockMvc.perform(post("/api/inventory/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "orderId": "",
                                  "skuCode": "IPHONE-15",
                                  "quantity": 0
                                }
                                """))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(inventoryService);
    }

    @Test
    void reserveInventory_returnsConflictWhenInsufficientStock() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Insufficient stock"))
                .when(inventoryService).reserveInventory(any());

        mockMvc.perform(post("/api/inventory/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "orderId": "ORD-102",
                                  "skuCode": "IPHONE-15",
                                  "quantity": 50
                                }
                                """))
                .andExpect(status().isConflict());
    }

    @Test
    void commitInventory_returnsOk() throws Exception {
        mockMvc.perform(post("/api/inventory/reservations/ORD-101/commit"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Inventory committed successfully"))
                .andExpect(jsonPath("$.orderId").value("ORD-101"));

        verify(inventoryService).commitInventory("ORD-101");
    }

    @Test
    void releaseInventory_returnsOk() throws Exception {
        mockMvc.perform(post("/api/inventory/reservations/ORD-101/release"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Inventory released successfully"))
                .andExpect(jsonPath("$.orderId").value("ORD-101"));

        verify(inventoryService).releaseInventory("ORD-101");
    }
}
